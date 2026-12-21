package dev.freeturn.client.vk;

import androidx.annotation.NonNull;

import java.util.Set;

/** Журнал созданных, но ещё не завершённых звонков: переживает падение процесса, чтобы звонки не оставались висеть. */
public interface CallLedger {
    @NonNull
    Set<String> pending();

    void add(@NonNull String callId);

    void remove(@NonNull String callId);
}
