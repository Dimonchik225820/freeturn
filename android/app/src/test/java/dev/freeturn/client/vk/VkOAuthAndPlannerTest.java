package dev.freeturn.client.vk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class VkOAuthAndPlannerTest {
    @Test
    public void extractsTokenFromRedirectFragment() {
        String url = "https://oauth.vk.ru/blank.html#access_token=vk1.a.AbCdEf0123456789_-xyz&expires_in=0&user_id=1";
        assertEquals("vk1.a.AbCdEf0123456789_-xyz", VkOAuth.extractToken(url));
    }

    @Test
    public void ignoresForeignHostsAndMissingTokens() {
        assertNull(VkOAuth.extractToken("https://evil.example/blank.html#access_token=abcdefghijklmnop12"));
        assertNull(VkOAuth.extractToken("https://oauth.vk.ru/blank.html#error=access_denied"));
        assertNull(VkOAuth.extractToken("https://oauth.vk.ru/blank.html"));
        assertNull(VkOAuth.extractToken("https://oauth.vk.ru/blank.html#access_token=short"));
    }

    @Test
    public void plansCallsByStreamsAndCapsThem() {
        assertEquals(1, AutoCallPlanner.callsFor(1, 12));
        assertEquals(1, AutoCallPlanner.callsFor(12, 12));
        assertEquals(2, AutoCallPlanner.callsFor(13, 12));
        assertEquals(6, AutoCallPlanner.callsFor(64, 12));
        assertEquals(AutoCallPlanner.MAX_CALLS, AutoCallPlanner.callsFor(1000, 12));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsNonPositiveStreams() {
        AutoCallPlanner.callsFor(0, 12);
    }
}
