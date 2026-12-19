package dev.freeturn.client.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** Оценка состояния подписки: уровень тревоги для UI и повод для уведомления. */
public final class AccessAdvisor {
    public static final long WARN_DAYS = 3;
    public static final double WARN_TRAFFIC_FRACTION = 0.9;

    public enum Level { OK, WARNING, CRITICAL }

    public enum Kind { EXPIRING, TRAFFIC_LOW }

    /** Предупреждение: что именно и сколько осталось (секунд либо байт). */
    public static final class Warning {
        private final Kind kind;
        private final long remaining;

        Warning(Kind kind, long remaining) {
            this.kind = kind;
            this.remaining = remaining;
        }

        public Kind kind() {
            return kind;
        }

        /** Для {@link Kind#EXPIRING} - секунды до окончания, для {@link Kind#TRAFFIC_LOW} - остаток байт. */
        public long remaining() {
            return remaining;
        }
    }

    private AccessAdvisor() {
    }

    @NonNull
    public static Level levelOf(@NonNull AccessProfile p, long nowSeconds) {
        boolean expired = p.hasExpiry() && p.secondsLeft(nowSeconds) == 0;
        boolean exhausted = p.hasTrafficLimit() && p.trafficUsed() >= p.trafficLimit();
        if (expired || exhausted) {
            return Level.CRITICAL;
        }
        return pending(p, nowSeconds) != null ? Level.WARNING : Level.OK;
    }

    /** Самое срочное предупреждение либо null, если подписка в порядке. Истёкшая/исчерпанная - не предупреждение. */
    @Nullable
    public static Warning pending(@NonNull AccessProfile p, long nowSeconds) {
        if (p.hasExpiry()) {
            long left = p.secondsLeft(nowSeconds);
            if (left > 0 && left <= WARN_DAYS * AccessProfile.SECONDS_PER_DAY) {
                return new Warning(Kind.EXPIRING, left);
            }
        }
        if (p.hasTrafficLimit() && p.trafficUsed() < p.trafficLimit()
                && p.trafficFraction() >= WARN_TRAFFIC_FRACTION) {
            return new Warning(Kind.TRAFFIC_LOW, p.trafficLeft());
        }
        return null;
    }

    /** Номер суток (UTC): уведомление каждого вида показывается не чаще раза в сутки. */
    public static long dayStamp(long nowSeconds) {
        return nowSeconds / AccessProfile.SECONDS_PER_DAY;
    }
}
