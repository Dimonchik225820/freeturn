package dev.freeturn.client.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.time.Instant;
import java.util.Collections;
import java.util.List;

/** Клиент глазами администратора: политика плюс текущий учёт (access.ClientView сервера). */
public final class ClientView {
    private final String id;
    private final String name;
    private final String comment;
    private final boolean disabled;
    private final ClientStatus status;
    @Nullable private final Instant createdAt;
    @Nullable private final Instant expiresAt;
    @Nullable private final Integer daysLeft;
    private final long trafficLimit;
    private final long trafficUsed;
    private final ResetPeriod resetPeriod;
    @Nullable private final Instant nextReset;
    private final int maxDevices;
    private final boolean bindDevices;
    private final int activeDevices;
    private final List<String> boundDevices;
    private final int activeSessions;
    @Nullable private final Instant lastSeen;

    private ClientView(Builder b) {
        this.id = b.id;
        this.name = b.name;
        this.comment = b.comment;
        this.disabled = b.disabled;
        this.status = b.status;
        this.createdAt = b.createdAt;
        this.expiresAt = b.expiresAt;
        this.daysLeft = b.daysLeft;
        this.trafficLimit = b.trafficLimit;
        this.trafficUsed = b.trafficUsed;
        this.resetPeriod = b.resetPeriod;
        this.nextReset = b.nextReset;
        this.maxDevices = b.maxDevices;
        this.bindDevices = b.bindDevices;
        this.activeDevices = b.activeDevices;
        this.boundDevices = Collections.unmodifiableList(b.boundDevices);
        this.activeSessions = b.activeSessions;
        this.lastSeen = b.lastSeen;
    }

    public String id() { return id; }
    public String name() { return name; }
    public String comment() { return comment; }
    public boolean disabled() { return disabled; }
    public ClientStatus status() { return status; }
    @Nullable public Instant createdAt() { return createdAt; }
    @Nullable public Instant expiresAt() { return expiresAt; }
    @Nullable public Integer daysLeft() { return daysLeft; }
    public long trafficLimit() { return trafficLimit; }
    public long trafficUsed() { return trafficUsed; }
    public ResetPeriod resetPeriod() { return resetPeriod; }
    @Nullable public Instant nextReset() { return nextReset; }
    public int maxDevices() { return maxDevices; }
    public boolean bindDevices() { return bindDevices; }
    public int activeDevices() { return activeDevices; }
    public List<String> boundDevices() { return boundDevices; }
    public int activeSessions() { return activeSessions; }
    @Nullable public Instant lastSeen() { return lastSeen; }

    /** Название для списков: имя, а при его отсутствии - сокращённый ID. */
    @NonNull
    public String displayName() {
        if (!name.isEmpty()) {
            return name;
        }
        return id.length() > 12 ? id.substring(0, 8) + "…" : id;
    }

    public static Builder builder(@NonNull String id) {
        return new Builder(id);
    }

    public static final class Builder {
        private final String id;
        private String name = "";
        private String comment = "";
        private boolean disabled;
        private ClientStatus status = ClientStatus.ACTIVE;
        private Instant createdAt;
        private Instant expiresAt;
        private Integer daysLeft;
        private long trafficLimit;
        private long trafficUsed;
        private ResetPeriod resetPeriod = ResetPeriod.NEVER;
        private Instant nextReset;
        private int maxDevices;
        private boolean bindDevices;
        private int activeDevices;
        private List<String> boundDevices = Collections.emptyList();
        private int activeSessions;
        private Instant lastSeen;

        private Builder(String id) {
            this.id = id;
        }

        public Builder name(String v) { name = v; return this; }
        public Builder comment(String v) { comment = v; return this; }
        public Builder disabled(boolean v) { disabled = v; return this; }
        public Builder status(ClientStatus v) { status = v; return this; }
        public Builder createdAt(@Nullable Instant v) { createdAt = v; return this; }
        public Builder expiresAt(@Nullable Instant v) { expiresAt = v; return this; }
        public Builder daysLeft(@Nullable Integer v) { daysLeft = v; return this; }
        public Builder trafficLimit(long v) { trafficLimit = v; return this; }
        public Builder trafficUsed(long v) { trafficUsed = v; return this; }
        public Builder resetPeriod(ResetPeriod v) { resetPeriod = v; return this; }
        public Builder nextReset(@Nullable Instant v) { nextReset = v; return this; }
        public Builder maxDevices(int v) { maxDevices = v; return this; }
        public Builder bindDevices(boolean v) { bindDevices = v; return this; }
        public Builder activeDevices(int v) { activeDevices = v; return this; }
        public Builder boundDevices(List<String> v) { boundDevices = v; return this; }
        public Builder activeSessions(int v) { activeSessions = v; return this; }
        public Builder lastSeen(@Nullable Instant v) { lastSeen = v; return this; }

        public ClientView build() {
            return new ClientView(this);
        }
    }
}
