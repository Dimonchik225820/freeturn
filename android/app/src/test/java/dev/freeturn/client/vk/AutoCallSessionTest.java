package dev.freeturn.client.vk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Queue;
import java.util.Set;

public class AutoCallSessionTest {
    private static final class MemoryLedger implements CallLedger {
        final Set<String> ids = new HashSet<>();

        @Override
        public Set<String> pending() {
            return new HashSet<>(ids);
        }

        @Override
        public void add(String callId) {
            ids.add(callId);
        }

        @Override
        public void remove(String callId) {
            ids.remove(callId);
        }
    }

    /** Программируемый API: очередь исходов для startCall, журнал завершённых звонков. */
    private static final class ScriptedApi extends VkCallsApi {
        final Queue<Object> outcomes = new LinkedList<>();
        final List<String> finished = new ArrayList<>();
        int counter;

        ScriptedApi() {
            super((url, headers, body) -> "");
        }

        @Override
        public StartedCall startCall(String token) throws IOException {
            Object o = outcomes.poll();
            if (o instanceof VkApiException) {
                throw (VkApiException) o;
            }
            counter++;
            return new StartedCall("call" + counter, "hash" + counter + "XYZ");
        }

        @Override
        public void finishCall(String token, String callId) {
            finished.add(callId);
        }
    }

    private final List<Long> sleeps = new ArrayList<>();
    private final AutoCallSession.Sleeper sleeper = sleeps::add;

    @Test
    public void opensRequestedNumberOfCallsAndPacesRequests() throws Exception {
        ScriptedApi api = new ScriptedApi();
        MemoryLedger ledger = new MemoryLedger();
        List<String> links = new AutoCallSession(api, ledger, sleeper).open("t", 3);
        assertEquals(3, links.size());
        assertEquals("https://vk.ru/call/join/hash1XYZ", links.get(0));
        assertEquals(2, sleeps.size());
        assertEquals(3, ledger.ids.size());
    }

    @Test
    public void closeFinishesEveryCallAndClearsLedger() throws Exception {
        ScriptedApi api = new ScriptedApi();
        MemoryLedger ledger = new MemoryLedger();
        AutoCallSession s = new AutoCallSession(api, ledger, sleeper);
        s.open("t", 2);
        s.close();
        assertEquals(2, api.finished.size());
        assertTrue(ledger.ids.isEmpty());
    }

    @Test
    public void staleCallsFromPreviousRunAreFinishedFirst() throws Exception {
        ScriptedApi api = new ScriptedApi();
        MemoryLedger ledger = new MemoryLedger();
        ledger.add("old1");
        new AutoCallSession(api, ledger, sleeper).open("t", 1);
        assertEquals(1, api.finished.size());
        assertEquals("old1", api.finished.get(0));
        assertTrue(!ledger.ids.contains("old1"));
    }

    @Test
    public void retriesTransientFailuresAndBacksOffOnRateLimit() throws Exception {
        ScriptedApi api = new ScriptedApi();
        api.outcomes.add(new VkApiException(VkApiException.RATE_LIMIT, "too many"));
        api.outcomes.add(new VkApiException(VkApiException.TRANSPORT, "net"));
        List<String> links = new AutoCallSession(api, new MemoryLedger(), sleeper).open("t", 1);
        assertEquals(1, links.size());
        assertTrue(sleeps.contains(AutoCallSession.RATE_LIMIT_BACKOFF_MS));
    }

    @Test
    public void partialSuccessReturnsWhatWasCreated() throws Exception {
        ScriptedApi api = new ScriptedApi();
        for (int i = 0; i < AutoCallSession.MAX_ATTEMPTS; i++) {
            api.outcomes.add(new VkApiException(VkApiException.TRANSPORT, "fail"));
        }
        // первый слот исчерпал попытки, второй проходит
        List<String> links = new AutoCallSession(api, new MemoryLedger(), sleeper).open("t", 2);
        assertEquals(1, links.size());
    }

    @Test
    public void invalidTokenAbortsAndReleasesAlreadyOpenedCalls() throws Exception {
        ScriptedApi api = new ScriptedApi();
        MemoryLedger ledger = new MemoryLedger();
        api.outcomes.add(null); // первый звонок создаётся
        api.outcomes.add(new VkApiException(5, "auth"));
        try {
            new AutoCallSession(api, ledger, sleeper).open("t", 3);
            fail();
        } catch (VkApiException e) {
            assertTrue(e.isTokenInvalid());
        }
        assertEquals(1, api.finished.size());
        assertTrue(ledger.ids.isEmpty());
    }

    @Test
    public void allFailuresRaiseLastError() {
        ScriptedApi api = new ScriptedApi();
        for (int i = 0; i < AutoCallSession.MAX_ATTEMPTS; i++) {
            api.outcomes.add(new VkApiException(9, "flood"));
        }
        try {
            new AutoCallSession(api, new MemoryLedger(), sleeper).open("t", 1);
            fail();
        } catch (VkApiException e) {
            assertEquals(9, e.code());
        } catch (Exception e) {
            fail();
        }
    }
}
