package dev.freeturn.client.model;

import androidx.annotation.NonNull;

/** Причина отказа сервера; коды совпадают с clientsdb.Reason ядра. */
public enum DenialReason {
    UNKNOWN(0),
    UNAUTHORIZED(1),
    DISABLED(2),
    EXPIRED(3),
    TRAFFIC_EXHAUSTED(4),
    DEVICE_LIMIT(5),
    HWID_REQUIRED(6);

    private final int code;

    DenialReason(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    @NonNull
    public static DenialReason fromCode(int code) {
        for (DenialReason r : values()) {
            if (r.code == code) {
                return r;
            }
        }
        return UNKNOWN;
    }
}
