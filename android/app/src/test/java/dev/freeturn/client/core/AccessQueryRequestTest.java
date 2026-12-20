package dev.freeturn.client.core;

import static org.junit.Assert.assertEquals;

import org.json.JSONObject;
import org.junit.Test;

import dev.freeturn.client.model.ServerProfile;

public class AccessQueryRequestTest {
    private static final String KEY = "ab".repeat(32);

    @Test
    public void carriesConnectionIdentity() throws Exception {
        ServerProfile p = ServerProfile.builder().peer("example.org:56000")
                .clientId("0123456789abcdef0123456789abcdef").obfProfile("rtpopus2").obfKey(KEY).build();
        JSONObject o = new JSONObject(AccessQueryRequest.build(p, "hw-1"));
        assertEquals("example.org:56000", o.getString("peer"));
        assertEquals("0123456789abcdef0123456789abcdef", o.getString("client_id"));
        assertEquals("hw-1", o.getString("hwid"));
        assertEquals("rtpopus2", o.getString("obf_profile"));
        assertEquals(KEY, o.getString("obf_key"));
    }

    @Test
    public void emptyObfProfileMeansCoreDefault() throws Exception {
        ServerProfile p = ServerProfile.builder().peer("1.2.3.4:1").clientId("0123456789abcdef0123456789abcdef")
                .obfKey(KEY).build();
        assertEquals("rtpopus3", new JSONObject(AccessQueryRequest.build(p, "h")).getString("obf_profile"));
    }
}
