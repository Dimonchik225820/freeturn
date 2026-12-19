package dev.freeturn.client.model;

import androidx.annotation.NonNull;

/** Сводное состояние клиента на сервере. */
public enum ClientStatus {
    ACTIVE("active"),
    DISABLED("disabled"),
    EXPIRED("expired"),
    EXHAUSTED("exhausted");

    private final String wire;

    ClientStatus(String wire) {
        this.wire = wire;
    }

    @NonNull
    public static ClientStatus fromWire(String value) {
        for (ClientStatus s : values()) {
            if (s.wire.equalsIgnoreCase(value)) {
                return s;
            }
        }
        return ACTIVE;
    }
}
