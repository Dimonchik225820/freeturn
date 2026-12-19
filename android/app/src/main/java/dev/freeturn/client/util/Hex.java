package dev.freeturn.client.util;

import androidx.annotation.NonNull;

import java.security.SecureRandom;
import java.util.Locale;
import java.util.regex.Pattern;

/** Hex-утилиты: генерация идентификаторов и проверка формата. */
public final class Hex {
    private static final char[] DIGITS = "0123456789abcdef".toCharArray();
    private static final Pattern CLIENT_ID = Pattern.compile("^[0-9a-f]{32}$");
    private static final Pattern OBF_KEY = Pattern.compile("^[0-9a-fA-F]{64}$");
    private static final SecureRandom RANDOM = new SecureRandom();

    private Hex() {
    }

    @NonNull
    public static String encode(@NonNull byte[] data) {
        char[] out = new char[data.length * 2];
        for (int i = 0; i < data.length; i++) {
            out[i * 2] = DIGITS[(data[i] >> 4) & 0xF];
            out[i * 2 + 1] = DIGITS[data[i] & 0xF];
        }
        return new String(out);
    }

    /** Случайный идентификатор клиента: 16 байт в hex (32 символа), как у сервера. */
    @NonNull
    public static String randomClientId() {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        return encode(b);
    }

    public static boolean isClientId(String s) {
        return s != null && CLIENT_ID.matcher(s.toLowerCase(Locale.ROOT)).matches();
    }

    public static boolean isObfKey(String s) {
        return s != null && OBF_KEY.matcher(s).matches();
    }
}
