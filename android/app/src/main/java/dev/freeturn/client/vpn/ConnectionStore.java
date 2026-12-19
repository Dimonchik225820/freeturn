package dev.freeturn.client.vpn;

import androidx.annotation.AnyThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import dev.freeturn.client.model.AccessInfo;

/**
 * Единый источник правды о подключении. Пишет сервис, читает UI. Хранит также отказ сервера, который ещё
 * не показан пользователю: диалог «Подписка закончилась» не должен потеряться, если приложение было закрыто.
 */
public final class ConnectionStore {
    private final MutableLiveData<ConnectionState> state = new MutableLiveData<>(ConnectionState.IDLE);
    private final Object lock = new Object();
    private ConnectionState current = ConnectionState.IDLE;
    @Nullable
    private AccessInfo pendingDenial;

    @NonNull
    public LiveData<ConnectionState> state() {
        return state;
    }

    @NonNull
    public ConnectionState current() {
        synchronized (lock) {
            return current;
        }
    }

    @AnyThread
    public void publish(@NonNull ConnectionState next) {
        synchronized (lock) {
            current = next;
            AccessInfo access = next.access();
            if (next.phase() == ConnectionState.Phase.ERROR && access.isDenied()) {
                pendingDenial = access;
            }
        }
        state.postValue(next);
    }

    /** Забирает непоказанный отказ сервера (один раз). */
    @Nullable
    public AccessInfo takePendingDenial() {
        synchronized (lock) {
            AccessInfo d = pendingDenial;
            pendingDenial = null;
            return d;
        }
    }
}
