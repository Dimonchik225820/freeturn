package dev.freeturn.client.util;

import androidx.annotation.NonNull;

/**
 * Base64url без паддинга (RFC 4648 §5). Собственная реализация: java.util.Base64 появился в API 26,
 * а минимальная версия приложения - 24; android.util.Base64 не работает в JVM-тестах.
 */
public final class Base64Url {
    private static final char[] ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".toCharArray();
    private static final int[] LOOKUP = new int[128];

    static {
        java.util.Arrays.fill(LOOKUP, -1);
        for (int i = 0; i < ALPHABET.length; i++) {
            LOOKUP[ALPHABET[i]] = i;
        }
    }

    private Base64Url() {
    }

    @NonNull
    public static String encode(@NonNull byte[] data) {
        StringBuilder sb = new StringBuilder((data.length * 4 + 2) / 3);
        int i = 0;
        for (; i + 2 < data.length; i += 3) {
            int v = (data[i] & 0xFF) << 16 | (data[i + 1] & 0xFF) << 8 | (data[i + 2] & 0xFF);
            sb.append(ALPHABET[v >> 18 & 63]).append(ALPHABET[v >> 12 & 63])
                    .append(ALPHABET[v >> 6 & 63]).append(ALPHABET[v & 63]);
        }
        int rest = data.length - i;
        if (rest == 1) {
            int v = (data[i] & 0xFF) << 16;
            sb.append(ALPHABET[v >> 18 & 63]).append(ALPHABET[v >> 12 & 63]);
        } else if (rest == 2) {
            int v = (data[i] & 0xFF) << 16 | (data[i + 1] & 0xFF) << 8;
            sb.append(ALPHABET[v >> 18 & 63]).append(ALPHABET[v >> 12 & 63]).append(ALPHABET[v >> 6 & 63]);
        }
        return sb.toString();
    }

    /** @throws IllegalArgumentException если строка не является корректным base64url. */
    @NonNull
    public static byte[] decode(@NonNull String text) {
        String s = text.trim();
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == '=') {
            end--;
        }
        if (end % 4 == 1) {
            throw new IllegalArgumentException("bad base64 length");
        }
        byte[] out = new byte[end * 3 / 4];
        int o = 0;
        int acc = 0;
        int bits = 0;
        for (int i = 0; i < end; i++) {
            char c = s.charAt(i);
            int v = c < 128 ? LOOKUP[c] : -1;
            if (v < 0) {
                throw new IllegalArgumentException("bad base64 character at " + i);
            }
            acc = acc << 6 | v;
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out[o++] = (byte) (acc >> bits & 0xFF);
            }
        }
        return o == out.length ? out : java.util.Arrays.copyOf(out, o);
    }
}
