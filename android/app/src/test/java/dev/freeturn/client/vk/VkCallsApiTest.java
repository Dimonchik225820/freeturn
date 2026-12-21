package dev.freeturn.client.vk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class VkCallsApiTest {
    private static final class FakeHttp implements HttpPoster {
        final List<String> urls = new ArrayList<>();
        final List<String> bodies = new ArrayList<>();
        final List<String> auth = new ArrayList<>();
        String reply;

        @Override
        public String post(String url, Map<String, String> headers, String body) {
            urls.add(url);
            bodies.add(body);
            auth.add(headers.get("Authorization"));
            return reply;
        }
    }

    @Test
    public void startCallSendsBearerTokenAndBuildsJoinLink() throws IOException {
        FakeHttp http = new FakeHttp();
        http.reply = "{\"response\":{\"call_id\":\"c1\",\"join_link\":\"https://vk.com/call/join/ABCdef12_-\","
                + "\"ok_join_link\":\"HASH_ok-123\"}}";
        StartedCall call = new VkCallsApi(http).startCall("tok");
        assertEquals("c1", call.callId());
        assertEquals("https://vk.ru/call/join/HASH_ok-123", call.joinLink());
        assertEquals("https://api.vk.ru/method/calls.start", http.urls.get(0));
        assertEquals("Bearer tok", http.auth.get(0));
        assertEquals("v=5.199", http.bodies.get(0));
    }

    @Test
    public void hashFallsBackToJoinLinkTail() throws IOException {
        FakeHttp http = new FakeHttp();
        http.reply = "{\"response\":{\"call_id\":\"c1\",\"join_link\":\"https://vk.com/call/join/TailHash99\"}}";
        assertEquals("https://vk.ru/call/join/TailHash99", new VkCallsApi(http).startCall("t").joinLink());
    }

    @Test
    public void rejectsSuspiciousHash() {
        FakeHttp http = new FakeHttp();
        http.reply = "{\"response\":{\"call_id\":\"c1\",\"ok_join_link\":\"a/../b\"}}";
        try {
            new VkCallsApi(http).startCall("t");
            fail();
        } catch (IOException expected) {
            assertTrue(expected instanceof VkApiException);
        }
    }

    @Test
    public void apiErrorCarriesCodeAndTokenInvalidFlag() {
        FakeHttp http = new FakeHttp();
        http.reply = "{\"error\":{\"error_code\":5,\"error_msg\":\"User authorization failed\"}}";
        try {
            new VkCallsApi(http).startCall("t");
            fail();
        } catch (VkApiException e) {
            assertEquals(5, e.code());
            assertTrue(e.isTokenInvalid());
        } catch (IOException e) {
            fail();
        }
    }

    @Test
    public void finishCallPassesCallId() throws IOException {
        FakeHttp http = new FakeHttp();
        http.reply = "{\"response\":1}";
        new VkCallsApi(http).finishCall("t", "c 1");
        assertEquals("https://api.vk.ru/method/calls.forceFinish", http.urls.get(0));
        assertEquals("call_id=c+1&v=5.199", http.bodies.get(0));
    }

    @Test
    public void nonJsonResponseIsTransportError() {
        FakeHttp http = new FakeHttp();
        http.reply = "<html>";
        try {
            new VkCallsApi(http).startCall("t");
            fail();
        } catch (VkApiException e) {
            assertEquals(VkApiException.TRANSPORT, e.code());
        } catch (IOException e) {
            fail();
        }
    }
}
