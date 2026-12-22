package dev.freeturn.client.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;

import java.util.Arrays;

import org.json.JSONObject;
import org.junit.Test;

import dev.freeturn.client.model.ServerProfile;
import dev.freeturn.client.model.TunnelMode;

public class CoreConfigFactoryTest {
    private static final String DEFAULTS = "{\"peer\":\"\",\"clientId\":\"\",\"provider\":\"vk\","
            + "\"turn\":{\"n\":0,\"transport\":\"tcp\",\"host\":\"\",\"port\":\"\"},"
            + "\"proxy\":{\"mode\":\"udp\",\"listen\":\"127.0.0.1:9000\"},"
            + "\"vk\":{\"links\":[],\"streamsPerCred\":12,\"platform\":\"mobile\"},"
            + "\"obf\":{\"profile\":\"rtpopus3\",\"key\":\"\",\"timingMs\":0},"
            + "\"tunnel\":{\"mode\":\"none\",\"config\":\"\",\"mtu\":1280},\"subUrl\":\"\"}";

    @Test
    public void overlaysProfileOnDefaults() throws Exception {
        ServerProfile p = ServerProfile.builder().peer("1.2.3.4:56000")
                .clientId("0123456789abcdef0123456789abcdef")
                .vkLinks(Arrays.asList("l1", "l2")).tunnelMode(TunnelMode.AWG)
                .wgConfig("[Interface]\nPrivateKey=k").mtu(1400).streams(6).build();
        JSONObject cfg = new JSONObject(CoreConfigFactory.build(p, "hwid-123", DEFAULTS));

        assertEquals("1.2.3.4:56000", cfg.getString("peer"));
        assertEquals("0123456789abcdef0123456789abcdef", cfg.getString("clientId"));
        assertEquals("hwid-123", cfg.getString("hwid"));
        assertEquals(3, cfg.getJSONObject("turn").optInt("n", -1));
        assertEquals("tcp", cfg.getJSONObject("turn").getString("transport"));
        assertEquals(2, cfg.getJSONObject("vk").optJSONArray("links").length());
        assertEquals(12, cfg.getJSONObject("vk").optInt("streamsPerCred", -1));
        assertEquals("awg", cfg.getJSONObject("tunnel").getString("mode"));
        assertEquals(1400, cfg.getJSONObject("tunnel").optInt("mtu", -1));
        assertEquals("[Interface]\nPrivateKey=k", cfg.getJSONObject("tunnel").getString("config"));
        assertEquals("udp", cfg.getJSONObject("proxy").getString("mode"));
    }

    @Test
    public void keepsDefaultObfuscationUnlessOverridden() throws Exception {
        ServerProfile base = ServerProfile.builder().peer("h:1").clientId("c").vkLinks(Arrays.asList("l")).build();
        JSONObject kept = new JSONObject(CoreConfigFactory.build(base, "h", DEFAULTS)).getJSONObject("obf");
        assertEquals("rtpopus3", kept.getString("profile"));
        assertEquals("", kept.getString("key"));

        ServerProfile custom = base.toBuilder().obfProfile("other").obfKey("ab".repeat(32)).build();
        JSONObject set = new JSONObject(CoreConfigFactory.build(custom, "h", DEFAULTS)).getJSONObject("obf");
        assertEquals("other", set.getString("profile"));
        assertEquals("ab".repeat(32), set.getString("key"));
    }

    @Test
    public void createsMissingSections() throws Exception {
        ServerProfile p = ServerProfile.builder().peer("h:1").clientId("c").vkLinks(Arrays.asList("l")).build();
        JSONObject cfg = new JSONObject(CoreConfigFactory.build(p, "x", "{}"));
        assertNotNull(cfg.optJSONObject("turn"));
        assertNotNull(cfg.optJSONObject("vk"));
        assertNotNull(cfg.optJSONObject("tunnel"));
        assertFalse(cfg.has("obf"));
    }

    @Test
    public void explicitLinksOverrideProfileLinks() throws Exception {
        ServerProfile p = ServerProfile.builder().peer("1.2.3.4:56000")
                .clientId("0123456789abcdef0123456789abcdef").vkLinks(Arrays.asList("saved")).build();
        JSONObject cfg = new JSONObject(CoreConfigFactory.build(p, "h", DEFAULTS,
                Arrays.asList("auto1", "auto2", "auto3")));
        assertEquals(3, cfg.getJSONObject("vk").optJSONArray("links").length());
        assertEquals("auto1", cfg.getJSONObject("vk").optJSONArray("links").getString(0));
    }

    @Test
    public void readsStreamsPerCredWithFallback() {
        assertEquals(12, CoreConfigFactory.streamsPerCred(DEFAULTS));
        assertEquals(12, CoreConfigFactory.streamsPerCred("{}"));
        assertEquals(12, CoreConfigFactory.streamsPerCred("not json"));
        assertEquals(4, CoreConfigFactory.streamsPerCred("{\"vk\":{\"streamsPerCred\":4}}"));
    }

    @Test
    public void totalStreamsAreSplitBetweenLinks() {
        assertEquals(12, CoreConfigFactory.streamsPerLink(12, 1));
        assertEquals(12, CoreConfigFactory.streamsPerLink(24, 2));
        assertEquals(10, CoreConfigFactory.streamsPerLink(64, 6));
        assertEquals(1, CoreConfigFactory.streamsPerLink(2, 3));
        assertEquals(8, CoreConfigFactory.streamsPerLink(8, 0));
    }
}
