package dev.freeturn.client.model;

import androidx.annotation.NonNull;

/** Вид встроенного туннеля ядра (`tunnel.mode`). */
public enum TunnelMode {
    WG("wg"),
    AWG("awg");

    private final String wire;

    TunnelMode(String wire) {
        this.wire = wire;
    }

    @NonNull
    public String wire() {
        return wire;
    }

    @NonNull
    public static TunnelMode fromWire(String value) {
        return AWG.wire.equalsIgnoreCase(value) ? AWG : WG;
    }
}
