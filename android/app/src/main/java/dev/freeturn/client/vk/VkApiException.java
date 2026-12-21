package dev.freeturn.client.vk;

import java.io.IOException;

/** Ошибка VK API: либо ответ с кодом ошибки, либо сбой транспорта (код {@link #TRANSPORT}). */
public final class VkApiException extends IOException {
    public static final int TRANSPORT = -1;
    public static final int RATE_LIMIT = 6;

    private final int code;

    public VkApiException(int code, String message) {
        super(message);
        this.code = code;
    }

    public VkApiException(String message, Throwable cause) {
        super(message, cause);
        this.code = TRANSPORT;
    }

    public int code() {
        return code;
    }

    /** Токен отозван, просрочен или недействителен: нужен новый вход. */
    public boolean isTokenInvalid() {
        return code == 4 || code == 5 || code == 27 || code == 28;
    }

    public boolean isRateLimited() {
        return code == RATE_LIMIT;
    }
}
