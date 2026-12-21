package dev.freeturn.client.vk;

import androidx.annotation.NonNull;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Звонки, созданные от имени пользователя на время одного подключения: открывает нужное число звонков,
 * отдаёт ссылки ядру и завершает звонки при остановке. Сам по себе не потокобезопасен: используется с одного потока.
 */
public final class AutoCallSession {
    /** Пауза между созданием звонков, чтобы не упереться в лимиты VK. */
    static final long REQUEST_INTERVAL_MS = 380;
    static final long RATE_LIMIT_BACKOFF_MS = 1_000;
    static final int MAX_ATTEMPTS = 3;

    /** Пауза (подменяется в тестах). */
    public interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    private final VkCallsApi api;
    private final CallLedger ledger;
    private final Sleeper sleeper;
    private final Map<String, String> open = new LinkedHashMap<>(); // callId -> token (для завершения)
    private String token;

    public AutoCallSession(@NonNull VkCallsApi api, @NonNull CallLedger ledger, @NonNull Sleeper sleeper) {
        this.api = api;
        this.ledger = ledger;
        this.sleeper = sleeper;
    }

    /**
     * Завершает звонки, оставшиеся от прошлого запуска (если процесс был убит), и создаёт {@code count} новых.
     *
     * @return ссылки созданных звонков; не меньше одной
     * @throws VkApiException токен недействителен ({@code isTokenInvalid()}) либо ни один звонок создать не удалось
     */
    @NonNull
    public List<String> open(@NonNull String token, int count) throws IOException, InterruptedException {
        this.token = token;
        closeStale();
        List<String> links = new ArrayList<>(count);
        VkApiException last = null;
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                sleeper.sleep(REQUEST_INTERVAL_MS);
            }
            try {
                StartedCall call = startWithRetries();
                open.put(call.callId(), token);
                ledger.add(call.callId());
                links.add(call.joinLink());
            } catch (VkApiException e) {
                if (e.isTokenInvalid()) {
                    close();
                    throw e;
                }
                last = e;
            }
        }
        if (links.isEmpty()) {
            throw last != null ? last : new VkApiException(VkApiException.TRANSPORT, "звонки не созданы");
        }
        return Collections.unmodifiableList(links);
    }

    /** Завершает все звонки сессии. Ошибки сети глотаются: звонок всё равно умрёт по таймауту VK. */
    public void close() {
        for (Map.Entry<String, String> e : new ArrayList<>(open.entrySet())) {
            finish(e.getValue(), e.getKey());
            open.remove(e.getKey());
        }
    }

    private void closeStale() {
        for (String callId : new ArrayList<>(ledger.pending())) {
            if (!open.containsKey(callId)) {
                finish(token, callId);
            }
        }
    }

    private void finish(String token, String callId) {
        try {
            api.finishCall(token, callId);
        } catch (IOException ignored) {
            // звонок уже закрыт, токен отозван или нет сети - в любом случае запись в журнале больше не нужна
        } finally {
            ledger.remove(callId);
        }
    }

    private StartedCall startWithRetries() throws IOException, InterruptedException {
        VkApiException last = null;
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            try {
                return api.startCall(token);
            } catch (VkApiException e) {
                if (e.isTokenInvalid()) {
                    throw e;
                }
                last = e;
                if (e.isRateLimited()) {
                    sleeper.sleep(RATE_LIMIT_BACKOFF_MS);
                }
            }
        }
        throw last;
    }
}
