package dev.freeturn.client.admin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import org.junit.Test;

import dev.freeturn.client.model.AdminSettings;
import dev.freeturn.client.model.ClientPatch;
import dev.freeturn.client.model.ClientView;

public class SshAdminClientTest {

    /** Исполнитель-заглушка: отдаёт заготовленные ответы по очереди и записывает команды. */
    private static final class FakeExecutor implements SshExecutor {
        final List<String> commands = new ArrayList<>();
        final Deque<Result> replies = new ArrayDeque<>();
        boolean closed;

        FakeExecutor reply(int code, String out, String err) {
            replies.add(new Result(code, out, err));
            return this;
        }

        @Override
        public Result exec(String command) {
            commands.add(command);
            return replies.remove();
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private static String view(String id, boolean disabled) {
        return "{\"id\":\"" + id + "\",\"disabled\":" + disabled + ",\"status\":\"active\"}";
    }

    private static SshAdminClient client(FakeExecutor ex) {
        return new SshAdminClient(ex, AdminSettings.builder().remoteBinary("/b/server").clientsFile("/c.json").build());
    }

    @Test
    public void listParsesClients() throws Exception {
        FakeExecutor ex = new FakeExecutor().reply(0, "{\"clients\":[" + view("a", false) + "," + view("b", true) + "]}", "");
        List<ClientView> list = client(ex).listClients();
        assertEquals(2, list.size());
        assertTrue(list.get(1).disabled());
        assertEquals("env CLIENTS_FILE='/c.json' '/b/server' clients list --json", ex.commands.get(0));
    }

    @Test
    public void updateRunsSetThenExtendThenToggleAndReturnsLastView() throws Exception {
        FakeExecutor ex = new FakeExecutor()
                .reply(0, view("id", false), "").reply(0, view("id", false), "").reply(0, view("id", true), "");
        ClientPatch p = ClientPatch.builder().name("N").extendDays(30).disabled(true).build();
        ClientView v = client(ex).updateClient("id", p);
        assertEquals(3, ex.commands.size());
        assertTrue(ex.commands.get(0).contains(" set 'id' '--name=N'"));
        assertTrue(ex.commands.get(1).contains(" extend 'id' 30"));
        assertTrue(ex.commands.get(2).contains(" disable 'id'"));
        assertTrue(v.disabled());
    }

    @Test
    public void emptyUpdateJustReadsTheClient() throws Exception {
        FakeExecutor ex = new FakeExecutor().reply(0, view("id", false), "");
        client(ex).updateClient("id", ClientPatch.builder().build());
        assertEquals(1, ex.commands.size());
        assertTrue(ex.commands.get(0).contains(" show 'id'"));
    }

    @Test
    public void createWithLifecycleFieldsAddsThenUpdates() throws Exception {
        FakeExecutor ex = new FakeExecutor().reply(0, view("new1", false), "").reply(0, view("new1", true), "");
        ClientView v = client(ex).createClient(null, ClientPatch.builder().name("X").disabled(true).build());
        assertEquals(2, ex.commands.size());
        assertTrue(ex.commands.get(0).contains(" add '--name=X'"));
        assertTrue(ex.commands.get(1).contains(" disable 'new1'"));
        assertEquals("new1", v.id());
    }

    @Test
    public void serverErrorsAreTyped() {
        FakeExecutor ex = new FakeExecutor()
                .reply(1, "", "{\"error\":{\"code\":\"not_found\",\"message\":\"client not found\"}}\n")
                .reply(1, "", "{\"error\":{\"code\":\"already_exists\",\"message\":\"dup\"}}\n")
                .reply(127, "", "sh: /b/server: not found\n")
                .reply(1, "", "Failed to open /c.json: permission denied\n");
        SshAdminClient c = client(ex);
        assertKind(AdminException.Kind.NOT_FOUND, () -> c.getClient("x"));
        assertKind(AdminException.Kind.CONFLICT, () -> c.createClient("x", ClientPatch.builder().build()));
        assertKind(AdminException.Kind.SERVER, c::listClients);
        assertKind(AdminException.Kind.SERVER, c::listClients);
    }

    @Test
    public void garbageOutputIsProtocolError() {
        FakeExecutor ex = new FakeExecutor().reply(0, "Welcome to Ubuntu\n", "");
        assertKind(AdminException.Kind.PROTOCOL, client(ex)::listClients);
    }

    @Test
    public void closeReleasesExecutor() {
        FakeExecutor ex = new FakeExecutor();
        client(ex).close();
        assertTrue(ex.closed);
    }

    private interface Call {
        void run() throws AdminException;
    }

    private static void assertKind(AdminException.Kind kind, Call call) {
        try {
            call.run();
            fail("expected " + kind);
        } catch (AdminException e) {
            assertEquals(kind, e.kind());
        }
    }
}
