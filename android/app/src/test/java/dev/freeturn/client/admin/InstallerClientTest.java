package dev.freeturn.client.admin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;

import org.junit.Assume;
import org.junit.Test;

import dev.freeturn.client.model.AdminSettings;

public class InstallerClientTest {
    private static final byte[] SCRIPT = "echo hello\n".getBytes(StandardCharsets.UTF_8);

    /** Исполнитель с заготовленными ответами. */
    private static final class Fake implements SshExecutor {
        final List<String> commands = new ArrayList<>();
        final List<Long> timeouts = new ArrayList<>();
        final List<Result> replies = new ArrayList<>();

        @Override
        public Result exec(String command) {
            return exec(command, 0);
        }

        @Override
        public Result exec(String command, long timeoutMs) {
            commands.add(command);
            timeouts.add(timeoutMs);
            return replies.remove(0);
        }

        @Override
        public void close() {
        }

        Fake reply(String stdout) {
            replies.add(new Result(0, stdout, ""));
            return this;
        }
    }

    private static AdminSettings ssh(String user) {
        return AdminSettings.builder().sshHost("h").sshUser(user).build();
    }

    private static String ok(String data) {
        return "{\"proto\":3,\"result\":\"ok\",\"data\":{" + data + "},\"logs\":[\"step one\"]}\n";
    }

    @Test
    public void probeParsesInstalledServer() throws Exception {
        Fake f = new Fake().reply(ok("\"installed\":true,\"running\":true,\"euid\":0,\"arch\":\"aarch64\","
                + "\"method\":\"systemd\",\"version\":\"v1.0.0\",\"config\":{\"host\":\"1.2.3.4\"}"));
        InstallerClient.Probe p = new InstallerClient(f, ssh("root"), SCRIPT, "").probe();
        assertTrue(p.installed);
        assertTrue(p.running);
        assertEquals(0, p.euid);
        assertEquals("aarch64", p.arch);
        assertEquals("v1.0.0", p.version);
        assertEquals("1.2.3.4", p.config.getString("host"));
    }

    @Test
    public void commandCarriesCompressedScriptAndQuotesArguments() throws Exception {
        Fake f = new Fake().reply(ok("\"installed\":false"));
        new InstallerClient(f, ssh("root"), SCRIPT, "me/fork").probe();
        String cmd = f.commands.get(0);
        assertTrue(cmd.contains("mktemp"));
        assertTrue(cmd.contains("env FT_REPO='me/fork' bash \"$f\" probe"));
        assertFalse(cmd.contains("sudo"));

        String payload = cmd.substring(cmd.indexOf("printf %s '") + 11);
        payload = payload.substring(0, payload.indexOf('\''));
        byte[] raw = Base64.getDecoder().decode(payload);
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(raw))) {
            assertEquals("echo hello\n", new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test
    public void nonRootUsesSudo() throws Exception {
        Fake f = new Fake().reply(ok("\"installed\":false"));
        new InstallerClient(f, ssh("deploy"), SCRIPT, "").probe();
        assertTrue(f.commands.get(0).contains("sudo -n env bash \"$f\" probe"));
    }

    @Test
    public void updateRunsApplyWithUpdateFlagAndLongTimeout() throws Exception {
        Fake f = new Fake().reply(ok("\"owner\":{\"client_id\":\"" + "a".repeat(32) + "\"}"));
        new InstallerClient(f, ssh("root"), SCRIPT, "me/fork").update();
        assertTrue(f.commands.get(0).contains("bash \"$f\" apply '--update'")
                || f.commands.get(0).contains("bash \"$f\" apply --update"));
        assertTrue(f.timeouts.get(0) >= 10 * 60_000);
    }

    @Test
    public void apiEnableSendsArgsAndParsesCredentials() throws Exception {
        Fake f = new Fake().reply(ok("\"enabled\":true,\"listen\":\"0.0.0.0:8443\",\"tls\":true,"
                + "\"token\":\"" + "t".repeat(64) + "\",\"cert_pin\":\"" + "ab".repeat(32) + "\",\"restarted\":true"));
        InstallerClient.ApiInfo api = new InstallerClient(f, ssh("root"), SCRIPT, "me/fork").apiEnable("0.0.0.0:8443", true);
        assertTrue(f.commands.get(0).contains("api-enable"));
        assertTrue(f.commands.get(0).contains("--api-listen=0.0.0.0:8443"));
        assertTrue(f.commands.get(0).contains("--api-tls=1"));
        assertTrue(api.enabled && api.tls && api.restarted);
        assertEquals(8443, api.port());
        assertEquals(64, api.token.length());
    }

    @Test
    public void apiEnableRejectsMalformedListenAddress() throws Exception {
        try {
            new InstallerClient(new Fake(), ssh("root"), SCRIPT, "me/fork").apiEnable("0.0.0.0:8443; rm -rf /", true);
            org.junit.Assert.fail("expected exception");
        } catch (AdminException e) {
            assertEquals(AdminException.Kind.INVALID, e.kind());
        }
    }

    @Test
    public void installUsesLongTimeoutAndParsesOwner() throws Exception {
        String conf = "[Interface]\nPrivateKey = K\n";
        String b64 = Base64.getEncoder().encodeToString(conf.getBytes(StandardCharsets.UTF_8));
        Fake f = new Fake().reply(ok("\"owner\":{\"client_id\":\"" + "a".repeat(32) + "\",\"pub\":\"P\",\"conf_b64\":\""
                + b64 + "\",\"link\":\"freeturn://x\"},\"obf_key\":\"" + "b".repeat(64) + "\",\"needs_restart\":false"));
        InstallerClient.InstallResult r = new InstallerClient(f, ssh("root"), SCRIPT, "")
                .install(InstallOptions.builder().host("1.2.3.4").repo("me/fork").build());
        assertEquals("a".repeat(32), r.owner.client.clientId);
        assertEquals(conf, r.owner.wgConfig);
        assertEquals("freeturn://x", r.owner.link);
        assertEquals("b".repeat(64), r.obfKey);
        assertEquals(1, r.logs.size());
        assertTrue(f.timeouts.get(0) >= 10 * 60_000);
        assertTrue(f.commands.get(0).contains("FT_REPO='me/fork'"));
        assertTrue(f.commands.get(0).contains("apply '--method=systemd'"));
    }

    @Test
    public void errorResponseBecomesAdminExceptionWithCode() {
        Fake f = new Fake().reply("{\"proto\":3,\"result\":\"err\",\"code\":\"not_installed\","
                + "\"msg\":\"сервер не установлен\",\"stage\":\"client_list\",\"logs\":[]}\n");
        try {
            new InstallerClient(f, ssh("root"), SCRIPT, "").clientList();
            fail("expected failure");
        } catch (AdminException e) {
            assertEquals(AdminException.Kind.NOT_FOUND, e.kind());
            assertEquals("not_installed", e.detail());
            assertTrue(e.getMessage().contains("client_list"));
        }
    }

    @Test
    public void clientOperationsParse() throws Exception {
        String conf = Base64.getEncoder().encodeToString("[Interface]\n".getBytes(StandardCharsets.UTF_8));
        Fake f = new Fake()
                .reply(ok("\"clients\":[{\"name\":\"owner\",\"client_id\":\"" + "1".repeat(32)
                        + "\",\"self\":true},{\"name\":\"bob\",\"client_id\":\"" + "2".repeat(32) + "\",\"self\":false}]"))
                .reply(ok("\"client\":{\"name\":\"alice\",\"client_id\":\"" + "3".repeat(32)
                        + "\",\"self\":false},\"conf_b64\":\"" + conf + "\",\"link\":\"freeturn://l\""))
                .reply(ok("\"removed\":true"));
        InstallerClient c = new InstallerClient(f, ssh("root"), SCRIPT, "");
        List<InstallerClient.ClientInfo> list = c.clientList();
        assertEquals(2, list.size());
        assertTrue(list.get(0).owner);
        InstallerClient.ClientConfig added = c.clientAdd("alice");
        assertEquals("3".repeat(32), added.client.clientId);
        assertEquals("[Interface]\n", added.wgConfig);
        c.clientRemove("alice");
        assertTrue(f.commands.get(1).contains("client-add '--name=alice'"));
        assertTrue(f.commands.get(2).contains("client-remove '--name=alice'"));
    }

    @Test
    public void findByClientIdIsCaseInsensitive() throws Exception {
        Fake f = new Fake().reply(ok("\"clients\":[{\"name\":\"bob\",\"client_id\":\"ABCDEF\",\"self\":false}]"));
        assertNotNull(new InstallerClient(f, ssh("root"), SCRIPT, "").findByClientId("abcdef"));
        Fake g = new Fake().reply(ok("\"clients\":[]"));
        assertNull(new InstallerClient(g, ssh("root"), SCRIPT, "").findByClientId("abcdef"));
    }

    @Test
    public void rejectsInvalidClientNamesBeforeTouchingTheServer() {
        Fake f = new Fake();
        InstallerClient c = new InstallerClient(f, ssh("root"), SCRIPT, "");
        for (String bad : new String[]{"", "-x", "a b", "a;b", "x".repeat(33), "имя"}) {
            try {
                c.clientAdd(bad);
                fail("accepted " + bad);
            } catch (AdminException e) {
                assertEquals(AdminException.Kind.INVALID, e.kind());
            }
        }
        assertTrue(f.commands.isEmpty());
    }

    @Test
    public void nonJsonOutputIsDescribed() {
        Fake f = new Fake();
        f.replies.add(new SshExecutor.Result(1, "", "sudo: a password is required"));
        try {
            new InstallerClient(f, ssh("deploy"), SCRIPT, "").probe();
            fail("expected failure");
        } catch (AdminException e) {
            assertTrue(e.getMessage().contains("sudo"));
        }
    }

    @Test
    public void unsupportedProtocolIsRejected() {
        Fake f = new Fake().reply("{\"proto\":2,\"result\":\"ok\",\"data\":{}}\n");
        try {
            new InstallerClient(f, ssh("root"), SCRIPT, "").probe();
            fail("expected failure");
        } catch (AdminException e) {
            assertEquals(AdminException.Kind.PROTOCOL, e.kind());
        }
    }

    // ---- настоящий install.sh -----------------------------------------------------------------------------

    /** Исполняет команду локально, подменяя только префикс установки. */
    private static final class LocalExecutor implements SshExecutor {
        private final Path prefix;

        LocalExecutor(Path prefix) {
            this.prefix = prefix;
        }

        @Override
        public Result exec(String command) throws AdminException {
            try {
                ProcessBuilder pb = new ProcessBuilder("bash", "-c", command);
                pb.environment().put("FT_PREFIX", prefix.toString());
                Process p = pb.start();
                p.getOutputStream().close();
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                ByteArrayOutputStream err = new ByteArrayOutputStream();
                Thread t = new Thread(() -> {
                    try {
                        p.getErrorStream().transferTo(err);
                    } catch (IOException ignored) {
                        // процесс завершён
                    }
                });
                t.start();
                p.getInputStream().transferTo(out);
                p.waitFor(30, TimeUnit.SECONDS);
                t.join();
                return new Result(p.exitValue(), out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
            } catch (IOException | InterruptedException e) {
                throw new AdminException(AdminException.Kind.NETWORK, e.getMessage());
            }
        }

        @Override
        public void close() {
        }
    }

    private static File realScript() {
        for (String candidate : new String[]{"../../core/scripts/install.sh", "core/scripts/install.sh",
                System.getProperty("freeturn.installer", "")}) {
            if (!candidate.isEmpty() && new File(candidate).isFile()) {
                return new File(candidate);
            }
        }
        return null;
    }

    @Test
    public void realInstallerAnswersProbeAndRejectsBadRepo() throws Exception {
        File script = realScript();
        Assume.assumeTrue("install.sh not found", script != null);
        Assume.assumeTrue("bash is required", new File("/bin/bash").exists() || new File("/usr/bin/bash").exists());
        Path prefix = Files.createTempDirectory("ft-prefix");
        byte[] bytes = Files.readAllBytes(script.toPath());

        InstallerClient c = new InstallerClient(new LocalExecutor(prefix), ssh("root"), bytes, "me/fork");
        InstallerClient.Probe p = c.probe();
        assertFalse(p.installed);
        assertFalse(p.arch.isEmpty());

        InstallerClient bad = new InstallerClient(new LocalExecutor(prefix), ssh("root"), bytes, "bad repo");
        try {
            bad.probe();
            fail("bad repository must be rejected by the installer");
        } catch (AdminException e) {
            assertEquals("bad_arg", e.detail());
        }

        try {
            c.clientList();
            fail("not installed");
        } catch (AdminException e) {
            assertEquals(AdminException.Kind.NOT_FOUND, e.kind());
        }
    }
}
