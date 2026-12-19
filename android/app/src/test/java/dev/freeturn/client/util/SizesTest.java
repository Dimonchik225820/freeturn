package dev.freeturn.client.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import org.junit.Test;

public class SizesTest {
    private static final String[] UNITS = {"B", "KB", "MB", "GB", "TB"};

    @Test
    public void gibParsing() {
        assertEquals(0, Sizes.gibToBytes(""));
        assertEquals(0, Sizes.gibToBytes("0"));
        assertEquals(50L << 30, Sizes.gibToBytes("50"));
        assertEquals((long) (1.5 * (1L << 30)), Sizes.gibToBytes("1,5"));
        assertEquals((long) (1.5 * (1L << 30)), Sizes.gibToBytes(" 1.5 "));
    }

    @Test
    public void gibParsingRejectsInvalid() {
        for (String bad : new String[]{"abc", "-1", "NaN", "Infinity", "99999999999"}) {
            try {
                Sizes.gibToBytes(bad);
                fail("accepted: " + bad);
            } catch (NumberFormatException expected) {
                // ok
            }
        }
    }

    @Test
    public void inputRoundTrip() {
        assertEquals("", Sizes.bytesToGibInput(0));
        assertEquals("50", Sizes.bytesToGibInput(50L << 30));
        assertEquals("1.5", Sizes.bytesToGibInput(Sizes.gibToBytes("1.5")));
        assertEquals("0.25", Sizes.bytesToGibInput(Sizes.gibToBytes("0.25")));
    }

    @Test
    public void formatting() {
        assertEquals("512 B", Sizes.format(512, UNITS));
        assertEquals("1.00 KB", Sizes.format(1024, UNITS));
        assertEquals("1.50 GB", Sizes.format(3L << 29, UNITS));
        assertEquals("12.5 MB", Sizes.format((long) (12.5 * (1 << 20)), UNITS));
        assertEquals("250 GB", Sizes.format(250L << 30, UNITS));
    }
}
