package dev.freeturn.client.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HexTest {
    @Test
    public void encodes() {
        assertEquals("00ff10", Hex.encode(new byte[]{0, (byte) 0xff, 0x10}));
    }

    @Test
    public void randomClientIdIsValidAndUnique() {
        String a = Hex.randomClientId();
        String b = Hex.randomClientId();
        assertTrue(Hex.isClientId(a));
        assertEquals(32, a.length());
        assertNotEquals(a, b);
    }

    @Test
    public void validators() {
        assertFalse(Hex.isClientId(null));
        assertFalse(Hex.isClientId("short"));
        assertFalse(Hex.isClientId("zz" + "0".repeat(30)));
        assertTrue(Hex.isClientId("0123456789ABCDEF0123456789abcdef"));
        assertTrue(Hex.isObfKey("a".repeat(64)));
        assertFalse(Hex.isObfKey("a".repeat(63)));
    }
}
