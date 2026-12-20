package dev.freeturn.client.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import dev.freeturn.client.R;
import dev.freeturn.client.admin.InstallerClient;

/** Показ реквизитов REST API (адрес, токен, отпечаток сертификата) с копированием в буфер обмена. */
final class RestApiDialog {
    private RestApiDialog() {
    }

    /** Адрес API для обращения снаружи. */
    @NonNull
    static String url(@NonNull String host, @NonNull InstallerClient.ApiInfo api) {
        String h = host.indexOf(':') >= 0 && !host.startsWith("[") ? "[" + host + "]" : host;
        return (api.tls ? "https://" : "http://") + h + ":" + api.port();
    }

    static void show(@NonNull AppCompatActivity activity, @NonNull String host, @NonNull InstallerClient.ApiInfo api) {
        show(activity, host, api, null);
    }

    /** @param onClose вызывается после закрытия диалога любым способом */
    static void show(@NonNull AppCompatActivity activity, @NonNull String host, @NonNull InstallerClient.ApiInfo api,
                     @androidx.annotation.Nullable Runnable onClose) {
        String url = url(host, api);
        StringBuilder sb = new StringBuilder();
        sb.append(activity.getString(R.string.rest_url)).append('\n').append(url).append("\n\n");
        sb.append(activity.getString(R.string.rest_token)).append('\n').append(api.token);
        if (api.tls && !api.ownCert && !api.certPin.isEmpty()) {
            sb.append("\n\n").append(activity.getString(R.string.rest_pin)).append('\n').append(api.certPin);
        }
        if (!api.tls) {
            sb.append("\n\n").append(activity.getString(R.string.rest_loopback_note));
        }
        if (api.restarted) {
            sb.append("\n\n").append(activity.getString(R.string.rest_restarted_note));
        }
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.rest_title)
                .setMessage(sb.toString())
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.rest_copy_token, (d, w) -> copy(activity, "token", api.token));
        if (api.tls && !api.ownCert && !api.certPin.isEmpty()) {
            builder.setNegativeButton(R.string.rest_copy_pin, (d, w) -> copy(activity, "pin", api.certPin));
        }
        if (onClose != null) {
            builder.setOnDismissListener(d -> onClose.run());
        }
        builder.show();
    }

    private static void copy(@NonNull Context context, @NonNull String label, @NonNull String value) {
        ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, value));
            Toast.makeText(context, R.string.copied, Toast.LENGTH_SHORT).show();
        }
    }
}
