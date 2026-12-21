package dev.freeturn.client.vk;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** Получение пользовательского токена VK: адрес авторизации и разбор перенаправления с токеном во фрагменте. */
public final class VkOAuth {
    /** Идентификатор приложения VK Calls и права на звонки; токен выдаётся после входа в аккаунт. */
    public static final String AUTH_URL = "https://oauth.vk.ru/authorize?client_id=7793118"
            + "&scope=1073737727&redirect_uri=https%3A%2F%2Foauth.vk.ru%2Fblank.html"
            + "&display=page&response_type=token&revoke=1&v=5.199";
    private static final String REDIRECT_PREFIX = "https://oauth.vk.ru/blank.html";

    private VkOAuth() {
    }

    /** Токен из адреса перенаправления (во фрагменте), либо null, если адрес не тот или токена нет. */
    @Nullable
    public static String extractToken(@NonNull String url) {
        if (!url.startsWith(REDIRECT_PREFIX)) {
            return null;
        }
        int hash = url.indexOf('#');
        if (hash < 0) {
            return null;
        }
        for (String pair : url.substring(hash + 1).split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && "access_token".equals(pair.substring(0, eq))) {
                String token = pair.substring(eq + 1);
                return token.matches("[A-Za-z0-9._~-]{16,512}") ? token : null;
            }
        }
        return null;
    }
}
