package dev.freeturn.client.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.View;

import androidx.annotation.ColorRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import dev.freeturn.client.R;
import dev.freeturn.client.databinding.ViewSubscriptionBinding;
import dev.freeturn.client.model.AccessAdvisor;
import dev.freeturn.client.model.AccessProfile;

/** Заполняет карточку подписки: срок, трафик, устройства и общий статус. */
public final class SubscriptionBinder {
    private SubscriptionBinder() {
    }

    /**
     * @param profile    профиль подписки или {@code null}, если данных нет (карточка скрывается)
     * @param liveBytes  трафик текущей сессии, ещё не учтённый в профиле
     * @param updatedAt  момент получения профиля в мс либо 0, если данные свежие и подпись не нужна
     */
    public static void bind(@NonNull ViewSubscriptionBinding b, @Nullable AccessProfile profile, long liveBytes,
                            long updatedAt) {
        if (profile == null) {
            b.subscriptionCard.setVisibility(View.GONE);
            return;
        }
        Context ctx = b.getRoot().getContext();
        b.subscriptionCard.setVisibility(View.VISIBLE);
        long now = System.currentTimeMillis() / 1000L;

        String name = profile.name();
        b.subscriptionName.setText(name == null || name.isEmpty() ? ctx.getString(R.string.sub_default_name) : name);

        b.daysValue.setText(Formatters.daysLeft(ctx, profile, now));
        b.daysCaption.setText(profile.hasExpiry()
                ? ctx.getString(R.string.sub_until, Formatters.date(ctx, profile.expiresAt()))
                : ctx.getString(R.string.sub_no_expiry));

        long used = profile.trafficUsed() + Math.max(0, liveBytes);
        b.trafficText.setText(Formatters.traffic(ctx, used, profile.trafficLimit()));
        if (profile.hasTrafficLimit()) {
            b.trafficProgress.setVisibility(View.VISIBLE);
            double fraction = Math.min(1.0, (double) used / (double) profile.trafficLimit());
            b.trafficProgress.setProgressCompat((int) Math.round(fraction * 1000), true);
        } else {
            b.trafficProgress.setVisibility(View.GONE);
        }
        if (profile.hasTrafficLimit() && profile.resetAt() > 0) {
            b.trafficReset.setVisibility(View.VISIBLE);
            b.trafficReset.setText(ctx.getString(R.string.sub_reset_on, Formatters.date(ctx, profile.resetAt())));
        } else {
            b.trafficReset.setVisibility(View.GONE);
        }

        b.devicesText.setText(Formatters.devices(ctx, profile.activeDevices(), profile.maxDevices()));

        AccessAdvisor.Level level = AccessAdvisor.levelOf(profile, now);
        int label;
        @ColorRes int color;
        switch (level) {
            case CRITICAL:
                label = R.string.sub_badge_critical;
                color = R.color.status_bad;
                break;
            case WARNING:
                label = R.string.sub_badge_warning;
                color = R.color.status_warn;
                break;
            case OK:
            default:
                label = R.string.sub_badge_ok;
                color = R.color.status_ok;
                break;
        }
        b.subscriptionBadge.setText(label);
        b.subscriptionBadge.setChipBackgroundColor(ColorStateList.valueOf(ContextCompat.getColor(ctx, color)));
        b.subscriptionBadge.setTextColor(ContextCompat.getColor(ctx, android.R.color.white));

        if (updatedAt > 0) {
            b.subscriptionUpdated.setVisibility(View.VISIBLE);
            b.subscriptionUpdated.setText(ctx.getString(R.string.sub_updated, Formatters.dateTime(ctx, updatedAt)));
        } else {
            b.subscriptionUpdated.setVisibility(View.GONE);
        }
    }
}
