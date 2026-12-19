package dev.freeturn.client.admin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.time.Instant;
import java.util.List;

import org.junit.Test;

import dev.freeturn.client.model.ClientStatus;
import dev.freeturn.client.model.ClientView;
import dev.freeturn.client.model.ResetPeriod;

public class ClientViewParserTest {
    static final String FULL = "{\"id\":\"0123456789abcdef0123456789abcdef\",\"name\":\"Alice\",\"comment\":\"c\","
            + "\"disabled\":false,\"status\":\"exhausted\",\"created_at\":\"2026-01-01T00:00:00Z\","
            + "\"expires_at\":\"2027-01-01T03:00:00+03:00\",\"days_left\":12,\"traffic_limit\":53687091200,"
            + "\"traffic_used\":1073741824,\"reset_period\":\"monthly\",\"next_reset\":\"2026-02-01T00:00:00Z\","
            + "\"max_devices\":2,\"bind_devices\":true,\"active_devices\":1,\"bound_devices\":[\"h1\",\"h2\"],"
            + "\"active_sessions\":4,\"last_seen\":\"2026-01-05T10:00:00.123456Z\"}";

    @Test
    public void parsesFullView() throws Exception {
        ClientView v = ClientViewParser.parseOne(FULL);
        assertEquals("Alice", v.displayName());
        assertEquals(ClientStatus.EXHAUSTED, v.status());
        assertEquals(Instant.parse("2027-01-01T00:00:00Z"), v.expiresAt());
        assertEquals(Integer.valueOf(12), v.daysLeft());
        assertEquals(50L << 30, v.trafficLimit());
        assertEquals(1L << 30, v.trafficUsed());
        assertEquals(ResetPeriod.MONTHLY, v.resetPeriod());
        assertEquals(2, v.maxDevices());
        assertTrue(v.bindDevices());
        assertEquals(2, v.boundDevices().size());
        assertEquals(4, v.activeSessions());
        assertEquals(Instant.parse("2026-01-05T10:00:00.123456Z"), v.lastSeen());
    }

    @Test
    public void minimalViewUsesDefaults() throws Exception {
        ClientView v = ClientViewParser.parseOne("{\"id\":\"abcdefghijklmnopqrstuvwxyz\",\"disabled\":true,\"status\":\"disabled\"}");
        assertNull(v.expiresAt());
        assertNull(v.daysLeft());
        assertEquals(0, v.trafficLimit());
        assertEquals(ResetPeriod.NEVER, v.resetPeriod());
        assertEquals("abcdefgh…", v.displayName());
        assertTrue(v.disabled());
        assertFalse(v.bindDevices());
    }

    @Test
    public void parsesList() throws Exception {
        List<ClientView> list = ClientViewParser.parseList("{\"clients\":[" + FULL + ",{\"id\":\"b\"}]}");
        assertEquals(2, list.size());
        assertEquals("b", list.get(1).id());
        assertTrue(ClientViewParser.parseList("{\"clients\":[]}").isEmpty());
        assertTrue(ClientViewParser.parseList("{}").isEmpty());
    }

    @Test
    public void malformedInputIsProtocolError() {
        for (String bad : new String[]{"", "oops", "[]", "{\"name\":\"no id\"}"}) {
            try {
                ClientViewParser.parseOne(bad);
                fail("accepted: " + bad);
            } catch (AdminException e) {
                assertEquals(AdminException.Kind.PROTOCOL, e.kind());
            }
        }
    }
}
