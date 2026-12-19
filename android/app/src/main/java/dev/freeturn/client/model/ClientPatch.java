package dev.freeturn.client.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.time.format.DateTimeFormatter;

/**
 * Изменение клиента: заданные поля применяются, остальные не трогаются (access.Patch сервера).
 * Одна модель для обоих транспортов администрирования - REST сериализует её в JSON,
 * SSH разворачивает в команды CLI.
 */
public final class ClientPatch {

    /** Новый срок подписки: конкретный момент либо «бессрочно». */
    public static final class Expiry {
        private static final Expiry NEVER = new Expiry(null);
        @Nullable private final Instant at;

        private Expiry(@Nullable Instant at) {
            this.at = at;
        }

        public static Expiry never() {
            return NEVER;
        }

        public static Expiry at(@NonNull Instant at) {
            return new Expiry(at);
        }

        public boolean isNever() {
            return at == null;
        }

        @Nullable
        public Instant instant() {
            return at;
        }

        /** RFC 3339 в UTC; пустая строка - бессрочно (как ждёт сервер). */
        @NonNull
        public String wire() {
            return at == null ? "" : DateTimeFormatter.ISO_INSTANT.format(at.truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
        }
    }

    @Nullable private final String name;
    @Nullable private final String comment;
    @Nullable private final Boolean disabled;
    @Nullable private final Expiry expiry;
    @Nullable private final Integer extendDays;
    @Nullable private final Long trafficLimit;
    @Nullable private final ResetPeriod resetPeriod;
    @Nullable private final Integer maxDevices;
    @Nullable private final Boolean bindDevices;

    private ClientPatch(Builder b) {
        name = b.name;
        comment = b.comment;
        disabled = b.disabled;
        expiry = b.expiry;
        extendDays = b.extendDays;
        trafficLimit = b.trafficLimit;
        resetPeriod = b.resetPeriod;
        maxDevices = b.maxDevices;
        bindDevices = b.bindDevices;
    }

    @Nullable public String name() { return name; }
    @Nullable public String comment() { return comment; }
    @Nullable public Boolean disabled() { return disabled; }
    @Nullable public Expiry expiry() { return expiry; }
    @Nullable public Integer extendDays() { return extendDays; }
    @Nullable public Long trafficLimit() { return trafficLimit; }
    @Nullable public ResetPeriod resetPeriod() { return resetPeriod; }
    @Nullable public Integer maxDevices() { return maxDevices; }
    @Nullable public Boolean bindDevices() { return bindDevices; }

    public boolean isEmpty() {
        return name == null && comment == null && disabled == null && expiry == null && extendDays == null
                && trafficLimit == null && resetPeriod == null && maxDevices == null && bindDevices == null;
    }

    /** Тело REST-запроса (PATCH, а для создания - вместе с id). */
    @NonNull
    public JSONObject toJson() {
        try {
            JSONObject o = new JSONObject();
            if (name != null) o.put("name", name);
            if (comment != null) o.put("comment", comment);
            if (disabled != null) o.put("disabled", disabled.booleanValue());
            if (expiry != null) o.put("expires_at", expiry.wire());
            if (extendDays != null) o.put("extend_days", extendDays.intValue());
            if (trafficLimit != null) o.put("traffic_limit", trafficLimit.longValue());
            if (resetPeriod != null) o.put("reset_period", resetPeriod.wire());
            if (maxDevices != null) o.put("max_devices", maxDevices.intValue());
            if (bindDevices != null) o.put("bind_devices", bindDevices.booleanValue());
            return o;
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private String name;
        private String comment;
        private Boolean disabled;
        private Expiry expiry;
        private Integer extendDays;
        private Long trafficLimit;
        private ResetPeriod resetPeriod;
        private Integer maxDevices;
        private Boolean bindDevices;

        public Builder name(@Nullable String v) { name = v; return this; }
        public Builder comment(@Nullable String v) { comment = v; return this; }
        public Builder disabled(@Nullable Boolean v) { disabled = v; return this; }
        public Builder expiry(@Nullable Expiry v) { expiry = v; return this; }
        public Builder extendDays(@Nullable Integer v) { extendDays = v; return this; }
        public Builder trafficLimit(@Nullable Long v) { trafficLimit = v; return this; }
        public Builder resetPeriod(@Nullable ResetPeriod v) { resetPeriod = v; return this; }
        public Builder maxDevices(@Nullable Integer v) { maxDevices = v; return this; }
        public Builder bindDevices(@Nullable Boolean v) { bindDevices = v; return this; }

        public ClientPatch build() {
            return new ClientPatch(this);
        }
    }
}
