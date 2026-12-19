package dev.freeturn.client.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;

import androidx.annotation.NonNull;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;

import dev.freeturn.client.util.Hex;

/**
 * Стабильный идентификатор устройства (HWID) для лимита устройств на сервере.
 * Производный от ANDROID_ID: переживает переустановку, но у разных устройств и разных пользователей
 * Android различается. ANDROID_ID не отдаётся наружу в открытом виде - только его хеш с солью приложения.
 * Если ANDROID_ID недоступен или заведомо сломан, используется случайное значение, сохранённое локально.
 */
public final class DeviceId {
    private static final String PREFS = "device";
    private static final String KEY_FALLBACK = "fallback_id";
    /** Известный нерабочий ANDROID_ID эмуляторов и старых прошивок. */
    private static final String BROKEN_ANDROID_ID = "9774d56d682e549c";

    private DeviceId() {
    }

    @NonNull
    public static String get(@NonNull Context context) {
        String androidId = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ANDROID_ID);
        if (androidId != null && !androidId.isEmpty() && !BROKEN_ANDROID_ID.equals(androidId)) {
            return hash(androidId);
        }
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String id = prefs.getString(KEY_FALLBACK, null);
        if (id == null) {
            id = Hex.randomClientId();
            prefs.edit().putString(KEY_FALLBACK, id).apply();
        }
        return id;
    }

    @NonNull
    static String hash(@NonNull String androidId) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(("freeturn.hwid.v1:" + androidId).getBytes(StandardCharsets.UTF_8));
            return Hex.encode(Arrays.copyOf(digest, 16));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
