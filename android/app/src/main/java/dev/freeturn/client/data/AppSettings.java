package dev.freeturn.client.data;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;

import dev.freeturn.client.model.AccessProfile;
import dev.freeturn.client.core.AccessParser;

import org.json.JSONException;
import org.json.JSONObject;

/** Настройки приложения и небольшие кэши (выбранный сервер, последний известный профиль подписки). */
public final class AppSettings {
    private static final String PREFS = "settings";
    private static final String KEY_SELECTED = "selected_server";
    private static final String KEY_THEME = "theme_mode";
    private static final String KEY_NOTIFY = "notify_subscription";
    private static final String KEY_AUTO_CALLS = "auto_calls";
    private static final String KEY_ACCESS_PREFIX = "access.";
    private static final String KEY_ACCESS_AT_PREFIX = "access_at.";
    private static final String KEY_WARNED_PREFIX = "warned.";

    private final SharedPreferences prefs;

    public AppSettings(@NonNull Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    @Nullable
    public String selectedServerId() {
        return prefs.getString(KEY_SELECTED, null);
    }

    public void setSelectedServerId(@Nullable String id) {
        prefs.edit().putString(KEY_SELECTED, id).apply();
    }

    /** Один из {@link AppCompatDelegate#MODE_NIGHT_FOLLOW_SYSTEM}, {@code MODE_NIGHT_NO}, {@code MODE_NIGHT_YES}. */
    public int themeMode() {
        return prefs.getInt(KEY_THEME, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }

    public void setThemeMode(int mode) {
        prefs.edit().putInt(KEY_THEME, mode).apply();
    }

    public boolean notifySubscription() {
        return prefs.getBoolean(KEY_NOTIFY, true);
    }

    public void setNotifySubscription(boolean enabled) {
        prefs.edit().putBoolean(KEY_NOTIFY, enabled).apply();
    }

    /** Авто-режим: звонки VK создаются от имени пользователя, ссылки вводить не нужно. */
    public boolean autoCalls() {
        return prefs.getBoolean(KEY_AUTO_CALLS, false);
    }

    public void setAutoCalls(boolean enabled) {
        prefs.edit().putBoolean(KEY_AUTO_CALLS, enabled).apply();
    }

    /** Запоминает последний профиль подписки сервера, чтобы показывать его и без подключения. */
    public void cacheAccess(@NonNull String serverId, @NonNull AccessProfile profile, long nowMillis) {
        prefs.edit()
                .putString(KEY_ACCESS_PREFIX + serverId, AccessParser.toJson(profile).toString())
                .putLong(KEY_ACCESS_AT_PREFIX + serverId, nowMillis)
                .apply();
    }

    @Nullable
    public AccessProfile cachedAccess(@NonNull String serverId) {
        String json = prefs.getString(KEY_ACCESS_PREFIX + serverId, null);
        if (json == null) {
            return null;
        }
        try {
            return AccessParser.profile(new JSONObject(json));
        } catch (JSONException e) {
            return null;
        }
    }

    /** Когда профиль был получен от сервера (мс), либо 0. */
    public long cachedAccessAt(@NonNull String serverId) {
        return prefs.getLong(KEY_ACCESS_AT_PREFIX + serverId, 0);
    }

    public void forgetServer(@NonNull String serverId) {
        SharedPreferences.Editor e = prefs.edit()
                .remove(KEY_ACCESS_PREFIX + serverId)
                .remove(KEY_ACCESS_AT_PREFIX + serverId)
                .remove(KEY_WARNED_PREFIX + serverId + ".EXPIRING")
                .remove(KEY_WARNED_PREFIX + serverId + ".TRAFFIC_LOW");
        if (serverId.equals(prefs.getString(KEY_SELECTED, null))) {
            e.remove(KEY_SELECTED);
        }
        e.apply();
    }

    /** Номер суток (UTC), в которые мы уже предупреждали о событии этого вида; -1 - никогда. */
    public long lastWarnedDay(@NonNull String serverId, @NonNull String kind) {
        return prefs.getLong(KEY_WARNED_PREFIX + serverId + "." + kind, -1);
    }

    public void setLastWarnedDay(@NonNull String serverId, @NonNull String kind, long day) {
        prefs.edit().putLong(KEY_WARNED_PREFIX + serverId + "." + kind, day).apply();
    }
}
