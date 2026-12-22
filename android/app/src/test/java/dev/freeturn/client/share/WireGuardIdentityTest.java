package dev.freeturn.client.share;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class WireGuardIdentityTest {
    private static final String OWNER = "[Interface]\nPrivateKey = aaaaBBBB+/0=\nAddress = 10.13.13.2/32\n";

    @Test
    public void readsPrivateKeyRegardlessOfNameCaseAndSpacing() {
        assertEquals("aaaaBBBB+/0=", WireGuardIdentity.privateKey(OWNER));
        assertEquals("Zz9=", WireGuardIdentity.privateKey("[Interface]\r\n  privatekey=Zz9=\r\n"));
        assertNull(WireGuardIdentity.privateKey("[Interface]\nAddress = 1.1.1.1/32"));
    }

    @Test
    public void detectsSamePeerEvenWithDifferentSettings() {
        assertTrue(WireGuardIdentity.samePeer(OWNER, "[Interface]\nPrivateKey=aaaaBBBB+/0=\nAddress=10.0.0.9/32"));
        assertFalse(WireGuardIdentity.samePeer(OWNER, "[Interface]\nPrivateKey = other="));
        assertFalse(WireGuardIdentity.samePeer("", ""));
    }
}
