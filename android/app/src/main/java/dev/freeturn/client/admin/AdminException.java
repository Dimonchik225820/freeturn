package dev.freeturn.client.admin;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** Ошибка административной операции с типизированной причиной, по которой UI подбирает сообщение. */
public final class AdminException extends Exception {

    public enum Kind {
        /** Неверный токен, пароль или ключ. */
        AUTH,
        NOT_FOUND,
        CONFLICT,
        /** Сервер отклонил данные запроса. */
        INVALID,
        /** Нет связи с сервером или таймаут. */
        NETWORK,
        /** Ключ SSH-хоста ещё не закреплён; {@link #detail()} - его отпечаток. */
        HOST_KEY_UNKNOWN,
        /** Ключ SSH-хоста изменился; {@link #detail()} - новый отпечаток. */
        HOST_KEY_CHANGED,
        /** Сертификат API не прошёл проверку; {@link #detail()} - SHA-256 в hex. */
        CERT_UNTRUSTED,
        /** Сервер вернул ошибку или недоступна команда управления. */
        SERVER,
        /** Ответ не удалось разобрать. */
        PROTOCOL,
        /** Администрирование не настроено. */
        NOT_CONFIGURED
    }

    private final Kind kind;
    @Nullable
    private final String detail;

    public AdminException(@NonNull Kind kind, @Nullable String message) {
        this(kind, message, null, null);
    }

    public AdminException(@NonNull Kind kind, @Nullable String message, @Nullable String detail,
                          @Nullable Throwable cause) {
        super(message == null ? kind.name() : message, cause);
        this.kind = kind;
        this.detail = detail;
    }

    @NonNull
    public Kind kind() {
        return kind;
    }

    @Nullable
    public String detail() {
        return detail;
    }
}
