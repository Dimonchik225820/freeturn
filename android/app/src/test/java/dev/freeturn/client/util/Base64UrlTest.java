package dev.freeturn.client.util;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import java.util.Random;

import org.junit.Test;

public class Base64UrlTest {

    @Test
    public void matchesJdkEncoderForAllTailLengths() {
        Random rnd = new Random(42);
        for (int len = 0; len < 64; len++) {
            byte[] data = new byte[len];
            rnd.nextBytes(data);
            String expected = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(data);
            assertEquals(expected, Base64Url.encode(data));
            assertArrayEquals(data, Base64Url.decode(expected));
        }
    }

    @Test
    public void decodeAcceptsPaddingAndWhitespace() {
        assertArrayEquals(new byte[]{'a', 'b'}, Base64Url.decode(" YWI= \n"));
    }

    @Test
    public void decodeRejectsGarbage() {
        for (String bad : new String[]{"a", "ab$d", "YW*", "é"}) {
            try {
                Base64Url.decode(bad);
                fail("accepted: " + bad);
            } catch (IllegalArgumentException expected) {
                // ok
            }
        }
    }
}
