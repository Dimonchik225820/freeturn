package dev.freeturn.client.admin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.List;

import org.junit.Test;

public class InstallOptionsTest {
    private static InstallOptions.Builder valid() {
        return InstallOptions.builder().host("203.0.113.7");
    }

    @Test
    public void defaultsProduceExpectedArguments() {
        List<String> args = valid().build().toArgs();
        assertEquals("--method=systemd", args.get(0));
        assertTrue(args.contains("--backend=new"));
        assertTrue(args.contains("--host=203.0.113.7"));
        assertTrue(args.contains("--listen-port=56000"));
        assertTrue(args.contains("--obf-profile=rtpopus3"));
        assertTrue(args.contains("--version=latest"));
        assertFalse(args.contains("--update"));
        for (String a : args) {
            assertFalse("unexpected key arg: " + a, a.startsWith("--obf-key="));
        }
    }

    @Test
    public void externalBackendRequiresConnect() {
        InstallOptions ok = valid().backend(InstallOptions.Backend.EXTERNAL).connect("10.0.0.2:51820").build();
        assertTrue(ok.toArgs().contains("--connect=10.0.0.2:51820"));
        assertTrue(valid().backend(InstallOptions.Backend.EXTERNAL).connect("[fd00::1]:51820").build()
                .toArgs().contains("--connect=[fd00::1]:51820"));
        assertInvalid(valid().backend(InstallOptions.Backend.EXTERNAL).connect("no-port"));
        assertInvalid(valid().backend(InstallOptions.Backend.EXTERNAL).connect("host:99999"));
    }

    @Test
    public void obfuscationKeyIsOmittedForNoneProfile() {
        String key = "ab".repeat(32);
        assertTrue(valid().obfKey(key).build().toArgs().contains("--obf-key=" + key));
        List<String> none = valid().obfProfile("none").obfKey(key).build().toArgs();
        assertFalse(none.contains("--obf-key=" + key));
        assertInvalid(valid().obfKey("short"));
    }

    @Test
    public void rejectsInjectionAndBadValues() {
        assertInvalid(valid().host("a; rm -rf /"));
        assertInvalid(valid().host(""));
        assertInvalid(valid().listenPort(0));
        assertInvalid(valid().listenPort(70000));
        assertInvalid(valid().obfProfile("custom"));
        assertInvalid(valid().version("latest; id"));
        assertInvalid(valid().repo("not a repo"));
        assertInvalid(valid().repo("a/b/c"));
    }

    @Test
    public void updateAndVersionArePassedThrough() {
        List<String> args = valid().version("v1.2.3").update(true).repo("me/fork").build().toArgs();
        assertTrue(args.contains("--version=v1.2.3"));
        assertTrue(args.contains("--update"));
    }

    private static void assertInvalid(InstallOptions.Builder b) {
        try {
            b.build().toArgs();
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // ok
        }
    }
}
