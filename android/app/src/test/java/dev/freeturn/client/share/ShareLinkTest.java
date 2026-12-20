package dev.freeturn.client.share;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.Arrays;

import org.junit.Test;

import dev.freeturn.client.model.AdminSettings;
import dev.freeturn.client.model.ServerProfile;
import dev.freeturn.client.model.TunnelMode;

public class ShareLinkTest {

    private static ServerProfile profile() {
        return ServerProfile.builder().name("Work").peer("198.51.100.7:56000")
                .clientId("fedcba9876543210fedcba9876543210")
                .vkLinks(Arrays.asList("https://vk.com/call/join/xyz"))
                .tunnelMode(TunnelMode.WG).wgConfig("[Interface]\nPrivateKey = abc\nAddress = 10.0.0.2/32\n")
                .admin(AdminSettings.builder().apiToken("SECRET-TOKEN").sshPassword("SECRET-PW").build())
                .build();
    }

    @Test
    public void roundTrip() throws Exception {
        ServerProfile p = profile();
        String link = ShareLink.encode(p);
        assertTrue(link.startsWith("freeturn://import?d="));
        assertTrue(ShareLink.looksLikeLink("  " + link + "\n"));
        ServerProfile back = ShareLink.decode("  " + link + "\n");
        assertEquals("Work", back.name());
        assertEquals(p.peer(), back.peer());
        assertEquals(p.clientId(), back.clientId());
        assertEquals(p.vkLinks(), back.vkLinks());
        assertEquals(p.wgConfig(), back.wgConfig());
        assertNotEquals(p.id(), back.id());
    }

    @Test
    public void neverLeaksAdminSecrets() throws Exception {
        String link = ShareLink.encode(profile());
        assertNull(ShareLink.decode(link).admin());
        // Полезная нагрузка сжата, но токен не должен встречаться и в открытом виде.
        assertFalse(link.contains("SECRET"));
    }

    @Test
    public void unicodeSurvives() throws Exception {
        ServerProfile p = profile().toBuilder().name("Дом 🏠").build();
        assertEquals("Дом 🏠", ShareLink.decode(ShareLink.encode(p)).name());
    }

    @Test
    public void rejectsGarbage() {
        String valid = ShareLink.encode(profile());
        String[] bad = {
                "", "https://example.com", "freeturn://import?d=", "freeturn://import?d=!!!",
                "freeturn://import?d=AAAA", valid.substring(0, valid.length() - 8),
        };
        for (String s : bad) {
            try {
                ShareLink.decode(s);
                fail("accepted: " + s);
            } catch (ShareLink.ParseException expected) {
                // ok
            }
        }
    }

    @Test
    public void ignoresTrailingQueryParameters() throws Exception {
        assertEquals("Work", ShareLink.decode(ShareLink.encode(profile()) + "&utm=1").name());
    }

    /** Ссылки, выданные настоящим scripts/install.sh (freeturn_uri). */
    private static final String INSTALLER_UDP = "freeturn://eyJ2IjoxLCJwcm92aWRlciI6InZrIiwicGVlciI6IjIwMy4wLjExMy43OjU2MDAwIiwib2JmIjoicnRwb3B1czMiLCJrZXkiOiJhYmFiYWJhYmFiYWJhYmFiYWJhYmFiYWJhYmFiYWJhYmFiYWJhYmFiYWJhYmFiYWJhYmFiYWJhYmFiYWJhYmFiIiwiY2lkIjoiMDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWYiLCJuYW1lIjoiYWxpY2UiLCJ3ZyI6IltJbnRlcmZhY2VdXG5Qcml2YXRlS2V5ID0gS0VZXG5BZGRyZXNzID0gMTAuMTMuMTMuMi8zMlxuXG5bUGVlcl1cblB1YmxpY0tleSA9IFBVQlxuRW5kcG9pbnQgPSAxMjcuMC4wLjE6OTAwMCJ9";
    private static final String INSTALLER_TCP = "freeturn://eyJ2IjoxLCJwcm92aWRlciI6InZrIiwicGVlciI6IjIwMy4wLjExMy43OjU2MDAwIiwibW9kZSI6InRjcCIsImNpZCI6IjAxMjM0NTY3ODlhYmNkZWYwMTIzNDU2Nzg5YWJjZGVmIiwibmFtZSI6ImJvYiJ9";

    @Test
    public void decodesInstallerLink() throws Exception {
        assertTrue(ShareLink.looksLikeLink(INSTALLER_UDP));
        ServerProfile p = ShareLink.decode(INSTALLER_UDP);
        assertEquals("alice", p.name());
        assertEquals("203.0.113.7:56000", p.peer());
        assertEquals("0123456789abcdef0123456789abcdef", p.clientId());
        assertEquals("rtpopus3", p.obfProfile());
        assertEquals(64, p.obfKey().length());
        assertTrue(p.wgConfig().startsWith("[Interface]\nPrivateKey = KEY"));
        assertTrue(p.wgConfig().contains("Endpoint = 127.0.0.1:9000"));
        assertTrue(p.vkLinks().isEmpty());
    }

    @Test
    public void rejectsInstallerLinkForTcpMode() {
        try {
            ShareLink.decode(INSTALLER_TCP);
            fail("tcp mode must be rejected");
        } catch (ShareLink.ParseException expected) {
            assertTrue(expected.getMessage().contains("tcp"));
        }
    }
}
