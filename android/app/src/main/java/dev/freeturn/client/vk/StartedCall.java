package dev.freeturn.client.vk;

import androidx.annotation.NonNull;

/** Созданный звонок: идентификатор для завершения и хеш для ссылки-приглашения. */
public final class StartedCall {
    private static final String JOIN_BASE = "https://vk.ru/call/join/";

    private final String callId;
    private final String hash;

    StartedCall(@NonNull String callId, @NonNull String hash) {
        this.callId = callId;
        this.hash = hash;
    }

    @NonNull
    public String callId() {
        return callId;
    }

    /** Ссылка вида {@code https://vk.ru/call/join/<hash>}, которую принимает ядро. */
    @NonNull
    public String joinLink() {
        return JOIN_BASE + hash;
    }
}
