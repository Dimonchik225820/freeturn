package dev.freeturn.client.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AccessProfileTest {
    private static final long DAY = AccessProfile.SECONDS_PER_DAY;

    @Test
    public void daysLeftUsesServerClock() {
        AccessProfile p = new AccessProfile("a", 1_000_000 + 3 * DAY + 100, 0, 0, 0, 0, 0, 1_000_000);
        assertEquals(3, p.daysLeft(9_999_999_999L));
        assertEquals(3 * DAY + 100, p.secondsLeft(0));
    }

    @Test
    public void daysLeftFallsBackToClientClockAndClampsAtZero() {
        AccessProfile noServerTime = new AccessProfile("a", 500 + 2 * DAY, 0, 0, 0, 0, 0, 0);
        assertEquals(2, noServerTime.daysLeft(500));
        AccessProfile expired = new AccessProfile("a", 100, 0, 0, 0, 0, 0, 5_000);
        assertEquals(0, expired.daysLeft(0));
        assertEquals(0, expired.secondsLeft(0));
    }

    @Test
    public void unlimitedFlags() {
        AccessProfile p = new AccessProfile(null, 0, 0, 123, 0, 0, 1, 10);
        assertFalse(p.hasExpiry());
        assertFalse(p.hasTrafficLimit());
        assertFalse(p.hasDeviceLimit());
        assertEquals(0.0, p.trafficFraction(), 0);
        assertEquals("", p.name());
    }

    @Test
    public void trafficFractionIsClamped() {
        AccessProfile half = new AccessProfile("", 0, 100, 50, 0, 0, 0, 0);
        assertEquals(0.5, half.trafficFraction(), 1e-9);
        assertEquals(50, half.trafficLeft());
        AccessProfile over = new AccessProfile("", 0, 100, 150, 0, 0, 0, 0);
        assertEquals(1.0, over.trafficFraction(), 0);
        assertEquals(0, over.trafficLeft());
        assertTrue(over.hasTrafficLimit());
    }
}
