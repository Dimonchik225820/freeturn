package dev.freeturn.client.model;

import androidx.annotation.Nullable;

/**
 * Профиль подписки, присланный сервером при подключении (clientsdb.Profile).
 * Нулевые лимиты означают «без ограничений».
 */
public final class AccessProfile {
    public static final long SECONDS_PER_DAY = 86_400L;

    private final String name;
    private final long expiresAt;
    private final long trafficLimit;
    private final long trafficUsed;
    private final long resetAt;
    private final int maxDevices;
    private final int activeDevices;
    private final long serverTime;

    public AccessProfile(@Nullable String name, long expiresAt, long trafficLimit, long trafficUsed,
                         long resetAt, int maxDevices, int activeDevices, long serverTime) {
        this.name = name == null ? "" : name;
        this.expiresAt = expiresAt;
        this.trafficLimit = trafficLimit;
        this.trafficUsed = trafficUsed;
        this.resetAt = resetAt;
        this.maxDevices = maxDevices;
        this.activeDevices = activeDevices;
        this.serverTime = serverTime;
    }

    public String name() {
        return name;
    }

    /** Unix-время окончания подписки; 0 - бессрочно. */
    public long expiresAt() {
        return expiresAt;
    }

    public boolean hasExpiry() {
        return expiresAt > 0;
    }

    /** Лимит за окно учёта в байтах; 0 - без лимита. */
    public long trafficLimit() {
        return trafficLimit;
    }

    public boolean hasTrafficLimit() {
        return trafficLimit > 0;
    }

    public long trafficUsed() {
        return trafficUsed;
    }

    /** Unix-время ближайшего сброса счётчика; 0 - не сбрасывается. */
    public long resetAt() {
        return resetAt;
    }

    /** Лимит устройств; 0 - без лимита. */
    public int maxDevices() {
        return maxDevices;
    }

    public boolean hasDeviceLimit() {
        return maxDevices > 0;
    }

    public int activeDevices() {
        return activeDevices;
    }

    public long serverTime() {
        return serverTime;
    }

    /**
     * Полных суток до окончания подписки по часам сервера (с запасом на {@code clientNow}, если сервер
     * время не прислал). Отрицательное значение недостижимо: после окончания возвращается 0.
     * Для бессрочной подписки метод бессмыслен - сначала проверьте {@link #hasExpiry()}.
     */
    public long daysLeft(long clientNowSeconds) {
        long now = serverTime > 0 ? serverTime : clientNowSeconds;
        long left = expiresAt - now;
        return left <= 0 ? 0 : left / SECONDS_PER_DAY;
    }

    /** Остаток секунд подписки (не меньше 0). */
    public long secondsLeft(long clientNowSeconds) {
        long now = serverTime > 0 ? serverTime : clientNowSeconds;
        return Math.max(0, expiresAt - now);
    }

    /** Доля использованного трафика в диапазоне [0, 1]; 0 без лимита. */
    public double trafficFraction() {
        if (!hasTrafficLimit()) {
            return 0;
        }
        return Math.min(1.0, (double) trafficUsed / (double) trafficLimit);
    }

    public long trafficLeft() {
        return hasTrafficLimit() ? Math.max(0, trafficLimit - trafficUsed) : 0;
    }
}
