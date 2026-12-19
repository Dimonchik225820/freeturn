package dev.freeturn.client.util;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Работа со строками Cookie для сессии VK. */
public final class VkCookies {
    /** Настоящая авторизованная кука. `remixnsid` выставляется и гостям, поэтому входом не считается. */
    private static final String AUTH_COOKIE = "remixsid";
    private static final int MIN_AUTH_VALUE_LENGTH = 10;

    private VkCookies() {
    }

    /**
     * Объединяет заголовки Cookie: дубликаты схлопываются (побеждает последний), значения DELETED удаляют куку.
     * Порядок списка - от менее приоритетных источников к более приоритетным.
     */
    @NonNull
    public static String merge(@NonNull List<String> headers) {
        Map<String, String> cookies = new LinkedHashMap<>();
        for (String raw : headers) {
            if (raw == null || raw.trim().isEmpty()) {
                continue;
            }
            for (String part : raw.split(";")) {
                if (part.indexOf('\r') >= 0 || part.indexOf('\n') >= 0) {
                    continue;
                }
                int eq = part.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String name = part.substring(0, eq).trim();
                String value = part.substring(eq + 1).trim();
                if (name.isEmpty()) {
                    continue;
                }
                if ("DELETED".equalsIgnoreCase(value)) {
                    cookies.remove(name);
                } else {
                    cookies.put(name, value);
                }
            }
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : cookies.entrySet()) {
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    /** Есть ли в заголовке авторизованная сессионная кука. */
    public static boolean hasAuthorizedSession(@Nullable String header) {
        if (header == null || header.trim().isEmpty()) {
            return false;
        }
        for (String part : header.split(";")) {
            int eq = part.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String name = part.substring(0, eq).trim().toLowerCase(Locale.ROOT);
            String value = part.substring(eq + 1).trim();
            if (AUTH_COOKIE.equals(name) && value.length() >= MIN_AUTH_VALUE_LENGTH
                    && !"DELETED".equalsIgnoreCase(value)) {
                return true;
            }
        }
        return false;
    }
}
