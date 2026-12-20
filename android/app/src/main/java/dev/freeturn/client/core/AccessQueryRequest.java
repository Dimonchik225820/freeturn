package dev.freeturn.client.core;

import androidx.annotation.NonNull;

import org.json.JSONException;
import org.json.JSONObject;

import dev.freeturn.client.model.ServerProfile;

/** Запрос профиля подписки напрямую у сервера (без TURN и без VPN): вход {@code Mobile.queryAccess}. */
public final class AccessQueryRequest {
    /** Время ожидания ответа сервера. */
    public static final int TIMEOUT_MS = 8000;
    /** Профиль, который ядро использует, когда в профиле сервера он не задан. */
    static final String DEFAULT_OBF_PROFILE = "rtpopus3";

    private AccessQueryRequest() {
    }

    /**
     * @param hwid стабильный идентификатор устройства (ядро хеширует его само)
     */
    @NonNull
    public static String build(@NonNull ServerProfile profile, @NonNull String hwid) {
        try {
            JSONObject o = new JSONObject();
            o.put("peer", profile.peer());
            o.put("client_id", profile.clientId());
            o.put("hwid", hwid);
            o.put("obf_profile", profile.obfProfile().isEmpty() ? DEFAULT_OBF_PROFILE : profile.obfProfile());
            o.put("obf_key", profile.obfKey());
            return o.toString();
        } catch (JSONException e) {
            throw new IllegalStateException("cannot build access query", e);
        }
    }
}
