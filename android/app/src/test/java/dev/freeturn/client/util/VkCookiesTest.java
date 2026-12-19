package dev.freeturn.client.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;

import org.junit.Test;

public class VkCookiesTest {
    @Test
    public void mergeLaterSourcesWinAndDeletedRemoves() {
        String merged = VkCookies.merge(Arrays.asList("a=1; b=2", null, "", "b=3; c=4", "a=DELETED; junk; =x"));
        assertEquals("b=3; c=4", merged);
    }

    @Test
    public void mergeSkipsHeaderInjection() {
        assertEquals("a=1", VkCookies.merge(Collections.singletonList("a=1; evil=1\r\nSet-Cookie: x=y")));
    }

    @Test
    public void authorizedSessionNeedsRealCookie() {
        assertTrue(VkCookies.hasAuthorizedSession("foo=bar; remixsid=abcdef0123456789"));
        assertTrue(VkCookies.hasAuthorizedSession("REMIXSID=abcdef0123456789"));
        assertFalse(VkCookies.hasAuthorizedSession("remixnsid=abcdef0123456789"));
        assertFalse(VkCookies.hasAuthorizedSession("remixsid=short"));
        assertFalse(VkCookies.hasAuthorizedSession("remixsid=DELETED"));
        assertFalse(VkCookies.hasAuthorizedSession(null));
        assertFalse(VkCookies.hasAuthorizedSession(""));
    }
}
