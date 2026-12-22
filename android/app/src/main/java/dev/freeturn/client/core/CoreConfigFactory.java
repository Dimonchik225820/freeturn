package dev.freeturn.client.core;

import androidx.annotation.NonNull;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import dev.freeturn.client.model.ServerProfile;

/**
 * Собирает JSON-конфиг ядра из профиля сервера поверх дефолтов ядра ({@code Mobile.defaultConfigJSON()}):
 * неизвестные приложению параметры остаются штатными и не ломаются при обновлении ядра.
 */
public final class CoreConfigFactory {
    private static final int DEFAULT_STREAMS_PER_CRED = 12;

    private CoreConfigFactory() {
    }

    /**
     * @param defaultsJson результат {@code Mobile.defaultConfigJSON()}
     * @param hwid         стабильный идентификатор устройства (ядро хеширует его само)
     */
    @NonNull
    public static String build(@NonNull ServerProfile profile, @NonNull String hwid, @NonNull String defaultsJson) {
        return build(profile, hwid, defaultsJson, profile.vkLinks());
    }

    /** То же, но с явным списком ссылок на звонки (авто-режим подставляет созданные звонки). */
    @NonNull
    public static String build(@NonNull ServerProfile profile, @NonNull String hwid, @NonNull String defaultsJson,
                               @NonNull java.util.List<String> vkLinks) {
        try {
            JSONObject cfg = new JSONObject(defaultsJson);
            cfg.put("peer", profile.peer());
            cfg.put("clientId", profile.clientId());
            cfg.put("hwid", hwid);
            cfg.put("provider", "vk");

            JSONObject turn = section(cfg, "turn");
            turn.put("n", streamsPerLink(profile.streams(), vkLinks.size()));

            JSONObject vk = section(cfg, "vk");
            JSONArray links = new JSONArray();
            for (String link : vkLinks) {
                links.put(link);
            }
            vk.put("links", links);

            if (!profile.obfProfile().isEmpty() || !profile.obfKey().isEmpty()) {
                JSONObject obf = section(cfg, "obf");
                if (!profile.obfProfile().isEmpty()) {
                    obf.put("profile", profile.obfProfile());
                }
                if (!profile.obfKey().isEmpty()) {
                    obf.put("key", profile.obfKey());
                }
            }

            JSONObject tunnel = section(cfg, "tunnel");
            tunnel.put("mode", profile.tunnelMode().wire());
            tunnel.put("config", profile.wgConfig());
            tunnel.put("mtu", profile.mtu());
            return cfg.toString();
        } catch (JSONException e) {
            throw new IllegalStateException("cannot build core config", e);
        }
    }

    /**
     * Ядро понимает {@code turn.n} как число потоков на КАЖДУЮ ссылку, а в приложении задаётся общее число.
     * Без деления несколько ссылок кратно раздували бы число TURN-аллокаций и упирались в квоту VK.
     */
    static int streamsPerLink(int totalStreams, int linkCount) {
        return Math.max(1, totalStreams / Math.max(1, linkCount));
    }

    /** Сколько потоков делят реквизиты одного звонка (из дефолтов ядра); при сбое разбора - штатные 12. */
    public static int streamsPerCred(@NonNull String defaultsJson) {
        try {
            JSONObject vk = new JSONObject(defaultsJson).optJSONObject("vk");
            int v = vk == null ? 0 : vk.optInt("streamsPerCred", 0);
            return v > 0 ? v : DEFAULT_STREAMS_PER_CRED;
        } catch (JSONException e) {
            return DEFAULT_STREAMS_PER_CRED;
        }
    }

    private static JSONObject section(JSONObject root, String key) throws JSONException {
        JSONObject o = root.optJSONObject(key);
        if (o == null) {
            o = new JSONObject();
            root.put(key, o);
        }
        return o;
    }
}
