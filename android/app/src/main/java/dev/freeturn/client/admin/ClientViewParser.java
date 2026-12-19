package dev.freeturn.client.admin;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

import dev.freeturn.client.model.ClientStatus;
import dev.freeturn.client.model.ClientView;
import dev.freeturn.client.model.ResetPeriod;

/** Разбор JSON-представления клиента (общий для REST и вывода CLI `--json`). */
final class ClientViewParser {
    private ClientViewParser() {
    }

    @NonNull
    static List<ClientView> parseList(@NonNull String json) throws AdminException {
        try {
            JSONObject root = new JSONObject(json);
            JSONArray arr = root.optJSONArray("clients");
            List<ClientView> out = new ArrayList<>(arr == null ? 0 : arr.length());
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    out.add(parse(arr.getJSONObject(i)));
                }
            }
            return out;
        } catch (JSONException e) {
            throw protocol(e);
        }
    }

    @NonNull
    static ClientView parseOne(@NonNull String json) throws AdminException {
        try {
            return parse(new JSONObject(json));
        } catch (JSONException e) {
            throw protocol(e);
        }
    }

    @NonNull
    static ClientView parse(@NonNull JSONObject o) throws JSONException {
        List<String> bound = new ArrayList<>();
        JSONArray devs = o.optJSONArray("bound_devices");
        if (devs != null) {
            for (int i = 0; i < devs.length(); i++) {
                bound.add(devs.getString(i));
            }
        }
        return ClientView.builder(o.getString("id"))
                .name(o.optString("name", ""))
                .comment(o.optString("comment", ""))
                .disabled(o.optBoolean("disabled", false))
                .status(ClientStatus.fromWire(o.optString("status", "active")))
                .createdAt(time(o, "created_at"))
                .expiresAt(time(o, "expires_at"))
                .daysLeft(o.has("days_left") ? Integer.valueOf(o.optInt("days_left")) : null)
                .trafficLimit(o.optLong("traffic_limit", 0))
                .trafficUsed(o.optLong("traffic_used", 0))
                .resetPeriod(ResetPeriod.fromWire(o.optString("reset_period", "")))
                .nextReset(time(o, "next_reset"))
                .maxDevices(o.optInt("max_devices", 0))
                .bindDevices(o.optBoolean("bind_devices", false))
                .activeDevices(o.optInt("active_devices", 0))
                .boundDevices(bound)
                .activeSessions(o.optInt("active_sessions", 0))
                .lastSeen(time(o, "last_seen"))
                .build();
    }

    @Nullable
    private static Instant time(JSONObject o, String key) {
        String s = o.optString(key, "");
        if (s.isEmpty()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(s).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static AdminException protocol(JSONException e) {
        return new AdminException(AdminException.Kind.PROTOCOL, "Unexpected server response", null, e);
    }
}
