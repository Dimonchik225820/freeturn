package dev.freeturn.client.vpn;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import dev.freeturn.client.R;
import dev.freeturn.client.model.AccessAdvisor;
import dev.freeturn.client.model.AccessProfile;
import dev.freeturn.client.model.DenialReason;
import dev.freeturn.client.ui.AccessTexts;
import dev.freeturn.client.ui.Formatters;
import dev.freeturn.client.ui.MainActivity;
import dev.freeturn.client.ui.VkLoginActivity;

/** Каналы и уведомления: статус туннеля (постоянное) и оповещения о подписке (разовые). */
public final class Notifications {
    public static final int ID_TUNNEL = 1;
    private static final int ID_DENIED = 2;
    private static final int ID_WARNING = 3;
    private static final int ID_AUTH = 4;

    private static final String CHANNEL_TUNNEL = "tunnel";
    private static final String CHANNEL_ALERTS = "alerts";

    private Notifications() {
    }

    /** Создаёт каналы; безопасно вызывать многократно. */
    public static void createChannels(@NonNull Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        NotificationChannel tunnel = new NotificationChannel(CHANNEL_TUNNEL,
                ctx.getString(R.string.channel_tunnel), NotificationManager.IMPORTANCE_LOW);
        tunnel.setShowBadge(false);
        NotificationChannel alerts = new NotificationChannel(CHANNEL_ALERTS,
                ctx.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_HIGH);
        nm.createNotificationChannel(tunnel);
        nm.createNotificationChannel(alerts);
    }

    @NonNull
    public static Notification tunnel(@NonNull Context ctx, @NonNull String title, @NonNull String text) {
        PendingIntent disconnect = PendingIntent.getService(ctx, 0,
                new Intent(ctx, TunnelService.class).setAction(TunnelService.ACTION_DISCONNECT),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new NotificationCompat.Builder(ctx, CHANNEL_TUNNEL)
                .setSmallIcon(R.drawable.ic_stat_vpn)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setContentIntent(openApp(ctx))
                .addAction(R.drawable.ic_stop_24, ctx.getString(R.string.action_disconnect), disconnect)
                .build();
    }

    public static void updateTunnel(@NonNull Context ctx, @NonNull Notification notification) {
        notify(ctx, ID_TUNNEL, notification);
    }

    public static void denied(@NonNull Context ctx, @NonNull DenialReason reason, @Nullable AccessProfile profile) {
        notify(ctx, ID_DENIED, alert(ctx)
                .setContentTitle(AccessTexts.title(ctx, reason))
                .setContentText(AccessTexts.message(ctx, reason, profile))
                .setStyle(new NotificationCompat.BigTextStyle().bigText(AccessTexts.message(ctx, reason, profile)))
                .build());
    }

    public static void warning(@NonNull Context ctx, @NonNull AccessAdvisor.Warning w) {
        String text = w.kind() == AccessAdvisor.Kind.EXPIRING
                ? ctx.getString(R.string.warn_expiring, Formatters.uptimeDays(ctx, w.remaining()))
                : ctx.getString(R.string.warn_traffic, Formatters.bytes(ctx, w.remaining()));
        notify(ctx, ID_WARNING, alert(ctx)
                .setContentTitle(ctx.getString(R.string.warn_title))
                .setContentText(text)
                .build());
    }

    public static void authRequired(@NonNull Context ctx) {
        PendingIntent pi = PendingIntent.getActivity(ctx, 1, new Intent(ctx, VkLoginActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        notify(ctx, ID_AUTH, alert(ctx)
                .setContentTitle(ctx.getString(R.string.vk_auth_title))
                .setContentText(ctx.getString(R.string.vk_auth_notification))
                .setContentIntent(pi)
                .build());
    }

    public static void clearAuthRequired(@NonNull Context ctx) {
        NotificationManagerCompat.from(ctx).cancel(ID_AUTH);
    }

    @NonNull
    private static NotificationCompat.Builder alert(@NonNull Context ctx) {
        return new NotificationCompat.Builder(ctx, CHANNEL_ALERTS)
                .setSmallIcon(R.drawable.ic_stat_vpn)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setContentIntent(openApp(ctx));
    }

    @NonNull
    private static PendingIntent openApp(@NonNull Context ctx) {
        return PendingIntent.getActivity(ctx, 2, new Intent(ctx, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static void notify(@NonNull Context ctx, int id, @NonNull Notification n) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        NotificationManagerCompat.from(ctx).notify(id, n);
    }
}
