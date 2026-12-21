package dev.freeturn.client.vk;

import androidx.annotation.NonNull;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Клиент методов VK API для звонков: создание звонка ({@code calls.start}) и его завершение ({@code calls.forceFinish}). */
public class VkCallsApi {
    static final String BASE_URL = "https://api.vk.ru/method/";
    static final String API_VERSION = "5.199";
    private static final Pattern HASH = Pattern.compile("[A-Za-z0-9_-]{4,128}");

    private final HttpPoster http;

    public VkCallsApi(@NonNull HttpPoster http) {
        this.http = http;
    }

    @NonNull
    public StartedCall startCall(@NonNull String token) throws IOException {
        JSONObject response = call("calls.start", token, Collections.emptyMap()).optJSONObject("response");
        return parseStarted(response);
    }

    public void finishCall(@NonNull String token, @NonNull String callId) throws IOException {
        call("calls.forceFinish", token, Collections.singletonMap("call_id", callId));
    }

    @NonNull
    static StartedCall parseStarted(JSONObject response) throws VkApiException {
        if (response == null) {
            throw new VkApiException(VkApiException.TRANSPORT, "calls.start: пустой ответ");
        }
        String callId = response.optString("call_id", "");
        String hash = response.optString("ok_join_link", "");
        if (hash.isEmpty()) {
            String link = response.optString("join_link", "");
            int slash = link.lastIndexOf('/');
            hash = (slash >= 0 ? link.substring(slash + 1) : link).trim();
        }
        if (callId.isEmpty() || !HASH.matcher(hash).matches()) {
            throw new VkApiException(VkApiException.TRANSPORT, "calls.start: некорректные call_id/ссылка");
        }
        return new StartedCall(callId, hash);
    }

    @NonNull
    private JSONObject call(String method, String token, Map<String, String> params) throws IOException {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Authorization", "Bearer " + token);
        String text = http.post(BASE_URL + method, headers, form(params));
        try {
            JSONObject json = new JSONObject(text);
            JSONObject error = json.optJSONObject("error");
            if (error != null) {
                throw new VkApiException(error.optInt("error_code", 1), error.optString("error_msg", ""));
            }
            return json;
        } catch (JSONException e) {
            throw new VkApiException(method + ": ответ не является JSON", e);
        }
    }

    private static String form(Map<String, String> params) {
        StringBuilder sb = new StringBuilder();
        try {
            for (Map.Entry<String, String> e : params.entrySet()) {
                sb.append(URLEncoder.encode(e.getKey(), "UTF-8")).append('=')
                        .append(URLEncoder.encode(e.getValue(), "UTF-8")).append('&');
            }
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
        return sb.append("v=").append(API_VERSION).toString();
    }
}
