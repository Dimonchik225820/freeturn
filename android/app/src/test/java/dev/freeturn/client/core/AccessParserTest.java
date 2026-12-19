package dev.freeturn.client.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import dev.freeturn.client.model.AccessInfo;
import dev.freeturn.client.model.AccessProfile;
import dev.freeturn.client.model.DenialReason;

public class AccessParserTest {

    @Test
    public void emptyAndBrokenInputGiveNone() {
        assertSame(AccessInfo.NONE, AccessParser.parse(null));
        assertSame(AccessInfo.NONE, AccessParser.parse(""));
        assertSame(AccessInfo.NONE, AccessParser.parse("{not json"));
        assertSame(AccessInfo.NONE, AccessParser.parse("{}"));
    }

    @Test
    public void parsesProfile() {
        AccessInfo info = AccessParser.parse("{\"profile\":{\"name\":\"Alice\",\"expires_at\":2000000000,"
                + "\"traffic_limit\":53687091200,\"traffic_used\":1024,\"reset_at\":1900000000,"
                + "\"max_devices\":3,\"active_devices\":1,\"server_time\":1800000000}}");
        assertFalse(info.isDenied());
        AccessProfile p = info.profile();
        assertNotNull(p);
        assertEquals("Alice", p.name());
        assertEquals(2_000_000_000L, p.expiresAt());
        assertEquals(50L << 30, p.trafficLimit());
        assertEquals(1024, p.trafficUsed());
        assertEquals(3, p.maxDevices());
        assertEquals(1, p.activeDevices());
        assertEquals(1_800_000_000L, p.serverTime());
    }

    @Test
    public void parsesDenialWithProfile() {
        AccessInfo info = AccessParser.parse("{\"denied\":{\"reason\":\"expired\",\"code\":3,"
                + "\"profile\":{\"expires_at\":1700000000,\"server_time\":1800000000}}}");
        assertTrue(info.isDenied());
        assertEquals(DenialReason.EXPIRED, info.denial());
        assertNotNull(info.profile());
        assertEquals(1_700_000_000L, info.profile().expiresAt());
        assertEquals(0, info.profile().daysLeft(0));
    }

    @Test
    public void denialWithoutProfileAndUnknownCode() {
        AccessInfo info = AccessParser.parse("{\"denied\":{\"reason\":\"x\",\"code\":99}}");
        assertEquals(DenialReason.UNKNOWN, info.denial());
        assertNull(info.profile());
    }

    @Test
    public void allKnownCodesMap() {
        for (DenialReason r : DenialReason.values()) {
            assertEquals(r, DenialReason.fromCode(r.code()));
        }
        assertEquals(DenialReason.DEVICE_LIMIT, DenialReason.fromCode(5));
        assertEquals(DenialReason.HWID_REQUIRED, DenialReason.fromCode(6));
    }
}
