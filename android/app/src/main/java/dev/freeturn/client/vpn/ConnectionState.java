package dev.freeturn.client.vpn;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import dev.freeturn.client.model.AccessInfo;

/** Неизменяемый снимок состояния подключения для UI. */
public final class ConnectionState {

    public enum Phase { IDLE, CONNECTING, CONNECTED, AUTH_REQUIRED, ERROR }

    public static final ConnectionState IDLE = new Builder(Phase.IDLE).build();

    private final Phase phase;
    @Nullable private final String serverId;
    private final int streams;
    private final int totalStreams;
    @Nullable private final String error;
    private final long txTotal;
    private final long rxTotal;
    private final long txRate;
    private final long rxRate;
    private final long connectedSinceMillis;
    private final AccessInfo access;

    private ConnectionState(Builder b) {
        phase = b.phase;
        serverId = b.serverId;
        streams = b.streams;
        totalStreams = b.totalStreams;
        error = b.error;
        txTotal = b.txTotal;
        rxTotal = b.rxTotal;
        txRate = b.txRate;
        rxRate = b.rxRate;
        connectedSinceMillis = b.connectedSinceMillis;
        access = b.access;
    }

    public Phase phase() { return phase; }
    @Nullable public String serverId() { return serverId; }
    public int streams() { return streams; }
    public int totalStreams() { return totalStreams; }
    @Nullable public String error() { return error; }
    public long txTotal() { return txTotal; }
    public long rxTotal() { return rxTotal; }
    public long txRate() { return txRate; }
    public long rxRate() { return rxRate; }
    /** Момент перехода в CONNECTED (мс); 0, если не подключено. */
    public long connectedSinceMillis() { return connectedSinceMillis; }
    public AccessInfo access() { return access; }

    /** Идёт ли подключение или работа туннеля (кнопка должна предлагать «Отключиться»). */
    public boolean isActive() {
        return phase == Phase.CONNECTING || phase == Phase.CONNECTED || phase == Phase.AUTH_REQUIRED;
    }

    @NonNull
    public Builder toBuilder() {
        return new Builder(phase).serverId(serverId).streams(streams, totalStreams).error(error)
                .traffic(txTotal, rxTotal, txRate, rxRate).connectedSince(connectedSinceMillis).access(access);
    }

    @NonNull
    public static Builder builder(@NonNull Phase phase) {
        return new Builder(phase);
    }

    public static final class Builder {
        private final Phase phase;
        private String serverId;
        private int streams;
        private int totalStreams;
        private String error;
        private long txTotal;
        private long rxTotal;
        private long txRate;
        private long rxRate;
        private long connectedSinceMillis;
        private AccessInfo access = AccessInfo.NONE;

        private Builder(Phase phase) {
            this.phase = phase;
        }

        public Builder serverId(@Nullable String v) { serverId = v; return this; }
        public Builder streams(int active, int total) { streams = active; totalStreams = total; return this; }
        public Builder error(@Nullable String v) { error = v; return this; }
        public Builder traffic(long tx, long rx, long txRate, long rxRate) {
            this.txTotal = tx;
            this.rxTotal = rx;
            this.txRate = txRate;
            this.rxRate = rxRate;
            return this;
        }
        public Builder connectedSince(long millis) { connectedSinceMillis = millis; return this; }
        public Builder access(@NonNull AccessInfo v) { access = v; return this; }

        public ConnectionState build() {
            return new ConnectionState(this);
        }
    }
}
