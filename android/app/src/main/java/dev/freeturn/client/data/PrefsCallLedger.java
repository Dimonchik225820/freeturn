package dev.freeturn.client.data;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;

import java.util.HashSet;
import java.util.Set;

import dev.freeturn.client.vk.CallLedger;

/** {@link CallLedger} в SharedPreferences. */
public final class PrefsCallLedger implements CallLedger {
    private static final String PREFS = "vk_calls";
    private static final String KEY_PENDING = "pending";

    private final SharedPreferences prefs;

    public PrefsCallLedger(@NonNull Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    @NonNull
    @Override
    public synchronized Set<String> pending() {
        return new HashSet<>(prefs.getStringSet(KEY_PENDING, new HashSet<>()));
    }

    @Override
    public synchronized void add(@NonNull String callId) {
        Set<String> set = pending();
        set.add(callId);
        prefs.edit().putStringSet(KEY_PENDING, set).apply();
    }

    @Override
    public synchronized void remove(@NonNull String callId) {
        Set<String> set = pending();
        if (set.remove(callId)) {
            prefs.edit().putStringSet(KEY_PENDING, set).apply();
        }
    }
}
