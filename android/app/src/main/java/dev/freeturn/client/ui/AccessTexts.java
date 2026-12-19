package dev.freeturn.client.ui;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import dev.freeturn.client.R;
import dev.freeturn.client.model.AccessProfile;
import dev.freeturn.client.model.DenialReason;

/** Тексты причин отказа сервера: заголовок и пояснение с подробностями из профиля. */
public final class AccessTexts {
    private AccessTexts() {
    }

    @NonNull
    public static String title(@NonNull Context ctx, @NonNull DenialReason reason) {
        return ctx.getString(titleRes(reason));
    }

    @StringRes
    private static int titleRes(@NonNull DenialReason reason) {
        switch (reason) {
            case EXPIRED: return R.string.denied_expired_title;
            case TRAFFIC_EXHAUSTED: return R.string.denied_traffic_title;
            case DEVICE_LIMIT: return R.string.denied_devices_title;
            case DISABLED: return R.string.denied_disabled_title;
            case HWID_REQUIRED: return R.string.denied_hwid_title;
            case UNAUTHORIZED: return R.string.denied_unauthorized_title;
            case UNKNOWN:
            default: return R.string.denied_unknown_title;
        }
    }

    /** Пояснение; {@code profile} (может быть null) добавляет конкретику: даты и объёмы. */
    @NonNull
    public static String message(@NonNull Context ctx, @NonNull DenialReason reason,
                                 @Nullable AccessProfile profile) {
        switch (reason) {
            case EXPIRED:
                if (profile != null && profile.hasExpiry()) {
                    return ctx.getString(R.string.denied_expired_message_date, Formatters.date(ctx, profile.expiresAt()));
                }
                return ctx.getString(R.string.denied_expired_message);
            case TRAFFIC_EXHAUSTED:
                if (profile != null && profile.hasTrafficLimit()) {
                    String used = Formatters.traffic(ctx, profile.trafficUsed(), profile.trafficLimit());
                    if (profile.resetAt() > 0) {
                        return ctx.getString(R.string.denied_traffic_message_reset, used,
                                Formatters.date(ctx, profile.resetAt()));
                    }
                    return ctx.getString(R.string.denied_traffic_message, used);
                }
                return ctx.getString(R.string.denied_traffic_message_plain);
            case DEVICE_LIMIT:
                if (profile != null && profile.hasDeviceLimit()) {
                    return ctx.getString(R.string.denied_devices_message_n, profile.maxDevices());
                }
                return ctx.getString(R.string.denied_devices_message);
            case DISABLED:
                return ctx.getString(R.string.denied_disabled_message);
            case HWID_REQUIRED:
                return ctx.getString(R.string.denied_hwid_message);
            case UNAUTHORIZED:
                return ctx.getString(R.string.denied_unauthorized_message);
            case UNKNOWN:
            default:
                return ctx.getString(R.string.denied_unknown_message);
        }
    }
}
