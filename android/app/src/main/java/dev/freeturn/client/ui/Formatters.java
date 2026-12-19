package dev.freeturn.client.ui;

import android.content.Context;
import android.text.format.DateFormat;

import androidx.annotation.NonNull;

import java.util.Date;
import java.util.Locale;

import dev.freeturn.client.R;
import dev.freeturn.client.model.AccessProfile;
import dev.freeturn.client.util.Sizes;

/** Локализованное форматирование объёмов, дат и сроков. */
public final class Formatters {
    private Formatters() {
    }

    @NonNull
    public static String bytes(@NonNull Context ctx, long bytes) {
        return Sizes.format(Math.max(0, bytes), ctx.getResources().getStringArray(R.array.size_units));
    }

    /** Скорость, например «1.20 МБ/с». */
    @NonNull
    public static String rate(@NonNull Context ctx, long bytesPerSecond) {
        return ctx.getString(R.string.fmt_rate, bytes(ctx, bytesPerSecond));
    }

    @NonNull
    public static String date(@NonNull Context ctx, long unixSeconds) {
        return DateFormat.getMediumDateFormat(ctx).format(new Date(unixSeconds * 1000L));
    }

    @NonNull
    public static String dateTime(@NonNull Context ctx, long unixMillis) {
        Date d = new Date(unixMillis);
        return DateFormat.getMediumDateFormat(ctx).format(d) + " " + DateFormat.getTimeFormat(ctx).format(d);
    }

    /** «Осталось 5 дн.», «Остался 1 день», «Меньше суток»; для бессрочной - «Бессрочно». */
    @NonNull
    public static String daysLeft(@NonNull Context ctx, @NonNull AccessProfile p, long nowSeconds) {
        if (!p.hasExpiry()) {
            return ctx.getString(R.string.sub_unlimited_time);
        }
        long seconds = p.secondsLeft(nowSeconds);
        if (seconds == 0) {
            return ctx.getString(R.string.sub_expired);
        }
        long days = p.daysLeft(nowSeconds);
        if (days == 0) {
            return ctx.getString(R.string.sub_less_than_day);
        }
        return ctx.getResources().getQuantityString(R.plurals.days_left, (int) Math.min(days, Integer.MAX_VALUE),
                (int) Math.min(days, Integer.MAX_VALUE));
    }

    /** «12.3 ГБ из 50 ГБ» либо «12.3 ГБ (без лимита)». */
    @NonNull
    public static String traffic(@NonNull Context ctx, long used, long limit) {
        if (limit <= 0) {
            return ctx.getString(R.string.fmt_traffic_unlimited, bytes(ctx, used));
        }
        return ctx.getString(R.string.fmt_traffic_of, bytes(ctx, used), bytes(ctx, limit));
    }

    /** «2 из 3» / «2 (без лимита)». */
    @NonNull
    public static String devices(@NonNull Context ctx, int active, int max) {
        if (max <= 0) {
            return ctx.getString(R.string.fmt_devices_unlimited, active);
        }
        return String.format(Locale.getDefault(), ctx.getString(R.string.fmt_devices_of), active, max);
    }

    /** Время работы: «1 ч 05 мин», «12 мин 03 с». */
    @NonNull
    public static String uptime(@NonNull Context ctx, long millis) {
        long s = Math.max(0, millis / 1000);
        long h = s / 3600;
        long m = s % 3600 / 60;
        long sec = s % 60;
        if (h > 0) {
            return ctx.getString(R.string.fmt_uptime_h, h, m);
        }
        return ctx.getString(R.string.fmt_uptime_m, m, sec);
    }

    /** Остаток времени в секундах в виде «2 дн.», «5 ч», «40 мин» (для предупреждений). */
    @NonNull
    public static String uptimeDays(@NonNull Context ctx, long seconds) {
        long days = seconds / AccessProfile.SECONDS_PER_DAY;
        if (days > 0) {
            return ctx.getResources().getQuantityString(R.plurals.days_short, (int) days, (int) days);
        }
        long hours = seconds / 3600;
        if (hours > 0) {
            return ctx.getString(R.string.fmt_hours, hours);
        }
        return ctx.getString(R.string.fmt_minutes, Math.max(1, seconds / 60));
    }
}
