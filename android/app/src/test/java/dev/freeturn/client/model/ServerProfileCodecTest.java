package dev.freeturn.client.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;

import org.json.JSONObject;
import org.junit.Test;

public class ServerProfileCodecTest {

    static ServerProfile sample() {
        return ServerProfile.builder()
                .name("Home").peer("203.0.113.5:56000").clientId("0123456789abcdef0123456789abcdef")
                .vkLinks(Arrays.asList("https://vk.com/call/join/aaa", "https://vk.com/call/join/bbb"))
                .tunnelMode(TunnelMode.AWG).wgConfig("[Interface]\nPrivateKey = x\n").mtu(1380).streams(8)
                .obfProfile("rtpopus3").obfKey("ab".repeat(32))
                .admin(AdminSettings.builder().transport(AdminSettings.Transport.REST)
                        .apiUrl("https://srv:8443").apiToken("t".repeat(40)).apiCertPin("aa:bb").managed(true)
                        .sshHost("h").sshPort(2222).sshUser("admin").sshAuth(AdminSettings.SshAuth.PASSWORD)
                        .sshPassword("pw").build())
                .build();
    }

    @Test
    public void roundTripKeepsEverything() throws Exception {
        ServerProfile p = sample();
        JSONObject json = new JSONObject(ServerProfileCodec.toJson(p, true).toString());
        ServerProfile back = ServerProfileCodec.fromJson(json, true);
        assertEquals(p.id(), back.id());
        assertEquals("Home", back.name());
        assertEquals(p.peer(), back.peer());
        assertEquals(p.vkLinks(), back.vkLinks());
        assertEquals(TunnelMode.AWG, back.tunnelMode());
        assertEquals(1380, back.mtu());
        assertEquals(8, back.streams());
        assertEquals(p.obfKey(), back.obfKey());
        AdminSettings a = back.admin();
        assertNotNull(a);
        assertEquals(AdminSettings.Transport.REST, a.transport());
        assertEquals("https://srv:8443", a.apiUrl());
        assertEquals("aa:bb", a.apiCertPin());
        assertTrue(a.managed());
        assertEquals(2222, a.sshPort());
        assertEquals(AdminSettings.SshAuth.PASSWORD, a.sshAuth());
        assertEquals("pw", a.sshPassword());
    }

    @Test
    public void adminSecretsAreOmittedOnRequest() throws Exception {
        JSONObject json = new JSONObject(ServerProfileCodec.toJson(sample(), false).toString());
        assertFalse(json.has("admin"));
        assertNull(ServerProfileCodec.fromJson(json, true).admin());
    }

    @Test
    public void importedProfileGetsFreshId() throws Exception {
        ServerProfile p = sample();
        JSONObject json = ServerProfileCodec.toJson(p, false);
        assertNotEquals(p.id(), ServerProfileCodec.fromJson(json, false).id());
    }

    @Test
    public void missingFieldsGetDefaults() throws Exception {
        ServerProfile p = ServerProfileCodec.fromJson(new JSONObject("{\"peer\":\"1.2.3.4:5\"}"), true);
        assertEquals(TunnelMode.WG, p.tunnelMode());
        assertEquals(ServerProfile.DEFAULT_MTU, p.mtu());
        assertEquals(ServerProfile.DEFAULT_STREAMS, p.streams());
        assertTrue(p.vkLinks().isEmpty());
        assertFalse(p.hasAdmin());
        assertEquals("1.2.3.4:5", p.displayName());
    }
}
