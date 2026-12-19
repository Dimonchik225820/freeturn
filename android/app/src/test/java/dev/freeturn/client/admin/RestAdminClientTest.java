package dev.freeturn.client.admin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import dev.freeturn.client.model.AdminSettings;
import dev.freeturn.client.model.ClientPatch;
import dev.freeturn.client.model.ClientView;
import dev.freeturn.client.model.ResetPeriod;

public class RestAdminClientTest {
    private static final String TOKEN = "t".repeat(40);

    private HttpServer server;
    private final List<String> requests = new ArrayList<>();
    private volatile int status = 200;
    private volatile String reply = "{}";
    private volatile String lastAuth;
    private volatile String lastBody;

    @Before
    public void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    @After
    public void stop() {
        server.stop(0);
    }

    private void handle(HttpExchange ex) throws IOException {
        requests.add(ex.getRequestMethod() + " " + ex.getRequestURI().getRawPath());
        lastAuth = ex.getRequestHeaders().getFirst("Authorization");
        lastBody = read(ex.getRequestBody());
        byte[] body = reply.getBytes(StandardCharsets.UTF_8);
        if (status == 204) {
            ex.sendResponseHeaders(204, -1);
        } else {
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status, body.length);
            ex.getResponseBody().write(body);
        }
        ex.close();
    }

    private static String read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private RestAdminClient client() throws AdminException {
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
        return new RestAdminClient(AdminSettings.builder().apiUrl(url).apiToken(TOKEN).build());
    }

    @Test
    public void listSendsBearerToken() throws Exception {
        reply = "{\"clients\":[" + ClientViewParserTest.FULL + "]}";
        List<ClientView> list = client().listClients();
        assertEquals(1, list.size());
        assertEquals("GET /v1/clients", requests.get(0));
        assertEquals("Bearer " + TOKEN, lastAuth);
    }

    @Test
    public void createSendsIdAndPatchFields() throws Exception {
        status = 201;
        reply = "{\"id\":\"abc\"}";
        ClientPatch p = ClientPatch.builder().name("Zed").trafficLimit(5L << 30).resetPeriod(ResetPeriod.WEEKLY)
                .maxDevices(2).bindDevices(false).expiry(ClientPatch.Expiry.never()).build();
        ClientView v = client().createClient("abc", p);
        assertEquals("abc", v.id());
        assertEquals("POST /v1/clients", requests.get(0));
        JSONObject body = new JSONObject(lastBody);
        assertEquals("abc", body.getString("id"));
        assertEquals("Zed", body.getString("name"));
        assertEquals(5L << 30, body.optLong("traffic_limit", -1));
        assertEquals("weekly", body.getString("reset_period"));
        assertEquals("", body.getString("expires_at"));
        assertEquals(2, body.optInt("max_devices", -1));
        assertTrue(body.has("bind_devices"));
    }

    @Test
    public void updateUsesPostAliasAndEscapesId() throws Exception {
        reply = "{\"id\":\"a b\"}";
        client().updateClient("a b", ClientPatch.builder().disabled(true).build());
        assertEquals("POST /v1/clients/a%20b", requests.get(0));
        assertEquals("{\"disabled\":true}", lastBody);
    }

    @Test
    public void emptyUpdateOnlyReads() throws Exception {
        reply = "{\"id\":\"x\"}";
        client().updateClient("x", ClientPatch.builder().build());
        assertEquals("GET /v1/clients/x", requests.get(0));
    }

    @Test
    public void deleteAcceptsNoContent() throws Exception {
        status = 204;
        client().deleteClient("x");
        assertEquals("DELETE /v1/clients/x", requests.get(0));
    }

    @Test
    public void resetEndpoints() throws Exception {
        reply = "{\"id\":\"x\"}";
        RestAdminClient c = client();
        c.resetUsage("x");
        c.resetDevices("x");
        assertEquals("POST /v1/clients/x/reset-usage", requests.get(0));
        assertEquals("POST /v1/clients/x/reset-devices", requests.get(1));
    }

    @Test
    public void httpStatusesMapToKinds() throws Exception {
        RestAdminClient c = client();
        assertKind(c, 401, "{\"error\":{\"code\":\"unauthorized\",\"message\":\"no\"}}", AdminException.Kind.AUTH);
        assertKind(c, 404, "{\"error\":{\"code\":\"not_found\",\"message\":\"no\"}}", AdminException.Kind.NOT_FOUND);
        assertKind(c, 409, "{\"error\":{\"code\":\"already_exists\",\"message\":\"no\"}}", AdminException.Kind.CONFLICT);
        assertKind(c, 400, "{\"error\":{\"code\":\"invalid_request\",\"message\":\"no\"}}", AdminException.Kind.INVALID);
        assertKind(c, 500, "{\"error\":{\"code\":\"internal\",\"message\":\"no\"}}", AdminException.Kind.SERVER);
        assertKind(c, 502, "<html>bad gateway</html>", AdminException.Kind.SERVER);
        assertKind(c, 401, "", AdminException.Kind.AUTH);
    }

    @Test
    public void unreachableServerIsNetworkError() throws Exception {
        RestAdminClient c = client();
        server.stop(0);
        try {
            c.listClients();
            fail();
        } catch (AdminException e) {
            assertEquals(AdminException.Kind.NETWORK, e.kind());
        }
    }

    @Test
    public void requiresUrlAndToken() {
        try {
            new RestAdminClient(AdminSettings.builder().apiToken(TOKEN).build());
            fail();
        } catch (AdminException e) {
            assertEquals(AdminException.Kind.NOT_CONFIGURED, e.kind());
        }
        try {
            new RestAdminClient(AdminSettings.builder().apiUrl("https://x").build());
            fail();
        } catch (AdminException e) {
            assertEquals(AdminException.Kind.NOT_CONFIGURED, e.kind());
        }
    }

    private void assertKind(RestAdminClient c, int httpStatus, String body, AdminException.Kind kind) {
        status = httpStatus;
        reply = body;
        try {
            c.getClient("x");
            fail("expected " + kind);
        } catch (AdminException e) {
            assertEquals(kind, e.kind());
        }
    }
}
