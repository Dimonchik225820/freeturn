package dev.freeturn.client.core;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import dev.freeturn.client.model.AccessInfo;
import dev.freeturn.client.model.AccessProfile;
import dev.freeturn.client.model.DenialReason;

/**
 * Разбор поля {@code Snapshot.Access} ядра:
 * {@code {"profile":{...},"denied":{"reason":"expired","code":3,"profile":{...}}}}.
 */
public final class AccessParser {
    private AccessParser() {
    }

    @NonNull
    public static AccessInfo parse(@Nullable String json) {
        if (json == null || json.isEmpty()) {
            return AccessInfo.NONE;
        }
        try {
            JSONObject root = new JSONObject(json);
            AccessProfile profile = profile(root.optJSONObject("profile"));
            DenialReason denial = null;
            JSONObject denied = root.optJSONObject("denied");
            if (denied != null) {
                denial = DenialReason.fromCode(denied.optInt("code", 0));
                AccessProfile fromDenial = profile(denied.optJSONObject("profile"));
                if (fromDenial != null) {
                    profile = fromDenial;
                }
            }
            return profile == null && denial == null ? AccessInfo.NONE : new AccessInfo(profile, denial);
        } catch (JSONException e) {
            return AccessInfo.NONE;
        }
    }

    /** Разбор одного объекта профиля (общий формат ядра и локального кэша). */
    @Nullable
    public static AccessProfile profile(@Nullable JSONObject o) {
        if (o == null) {
            return null;
        }
        return new AccessProfile(
                o.optString("name", ""),
                o.optLong("expires_at", 0),
                o.optLong("traffic_limit", 0),
                o.optLong("traffic_used", 0),
                o.optLong("reset_at", 0),
                o.optInt("max_devices", 0),
                o.optInt("active_devices", 0),
                o.optLong("server_time", 0));
    }

    /** Обратное преобразование: тот же формат, что присылает ядро. */
    @NonNull
    public static JSONObject toJson(@NonNull AccessProfile p) {
        try {
            JSONObject o = new JSONObject();
            o.put("name", p.name());
            o.put("expires_at", p.expiresAt());
            o.put("traffic_limit", p.trafficLimit());
            o.put("traffic_used", p.trafficUsed());
            o.put("reset_at", p.resetAt());
            o.put("max_devices", p.maxDevices());
            o.put("active_devices", p.activeDevices());
            o.put("server_time", p.serverTime());
            return o;
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }
}
