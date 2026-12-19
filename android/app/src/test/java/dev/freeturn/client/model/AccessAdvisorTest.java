package dev.freeturn.client.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class AccessAdvisorTest {
    private static final long DAY = AccessProfile.SECONDS_PER_DAY;
    private static final long NOW = 1_800_000_000L;

    private static AccessProfile profile(long expiresAt, long limit, long used) {
        return new AccessProfile("", expiresAt, limit, used, 0, 0, 0, NOW);
    }

    @Test
    public void unlimitedIsOk() {
        assertEquals(AccessAdvisor.Level.OK, AccessAdvisor.levelOf(profile(0, 0, 123456), NOW));
        assertNull(AccessAdvisor.pending(profile(0, 0, 0), NOW));
    }

    @Test
    public void expiryThresholds() {
        assertEquals(AccessAdvisor.Level.OK, AccessAdvisor.levelOf(profile(NOW + 10 * DAY, 0, 0), NOW));
        AccessProfile soon = profile(NOW + 2 * DAY, 0, 0);
        assertEquals(AccessAdvisor.Level.WARNING, AccessAdvisor.levelOf(soon, NOW));
        AccessAdvisor.Warning w = AccessAdvisor.pending(soon, NOW);
        assertNotNull(w);
        assertEquals(AccessAdvisor.Kind.EXPIRING, w.kind());
        assertEquals(2 * DAY, w.remaining());
        assertEquals(AccessAdvisor.Level.CRITICAL, AccessAdvisor.levelOf(profile(NOW - 1, 0, 0), NOW));
        assertNull(AccessAdvisor.pending(profile(NOW - 1, 0, 0), NOW));
    }

    @Test
    public void trafficThresholds() {
        assertEquals(AccessAdvisor.Level.OK, AccessAdvisor.levelOf(profile(0, 100, 50), NOW));
        AccessProfile low = profile(0, 100, 95);
        assertEquals(AccessAdvisor.Level.WARNING, AccessAdvisor.levelOf(low, NOW));
        assertEquals(5, AccessAdvisor.pending(low, NOW).remaining());
        assertEquals(AccessAdvisor.Kind.TRAFFIC_LOW, AccessAdvisor.pending(low, NOW).kind());
        assertEquals(AccessAdvisor.Level.CRITICAL, AccessAdvisor.levelOf(profile(0, 100, 100), NOW));
    }

    @Test
    public void expiryOutranksTraffic() {
        AccessProfile both = profile(NOW + DAY, 100, 99);
        assertEquals(AccessAdvisor.Kind.EXPIRING, AccessAdvisor.pending(both, NOW).kind());
    }

    @Test
    public void dayStampChangesAtUtcMidnight() {
        assertEquals(AccessAdvisor.dayStamp(DAY * 5), AccessAdvisor.dayStamp(DAY * 6 - 1));
        assertEquals(AccessAdvisor.dayStamp(DAY * 5) + 1, AccessAdvisor.dayStamp(DAY * 6));
    }
}
