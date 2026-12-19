package dev.freeturn.client.model;

import androidx.annotation.NonNull;

/** Период обнуления счётчика трафика; wire-значения совпадают с серверным API. */
public enum ResetPeriod {
    NEVER(""),
    DAILY("daily"),
    WEEKLY("weekly"),
    MONTHLY("monthly");

    private final String wire;

    ResetPeriod(String wire) {
        this.wire = wire;
    }

    /** Значение для REST (пустая строка - без сброса). */
    @NonNull
    public String wire() {
        return wire;
    }

    /** Значение для CLI (`--reset`). */
    @NonNull
    public String cliValue() {
        return this == NEVER ? "none" : wire;
    }

    @NonNull
    public static ResetPeriod fromWire(String value) {
        if (value != null) {
            for (ResetPeriod p : values()) {
                if (p.wire.equalsIgnoreCase(value.trim())) {
                    return p;
                }
            }
        }
        return NEVER;
    }
}
