package dev.freeturn.client.ui;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.StringRes;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.function.Consumer;

import dev.freeturn.client.R;
import dev.freeturn.client.admin.AdminException;

/**
 * Единое представление ошибок администрирования. Для неизвестного или изменившегося ключа SSH-хоста и
 * непроверенного сертификата предлагает явное доверие к отпечатку; решение принимает вызывающая сторона.
 */
public final class AdminErrorDialog {
    private AdminErrorDialog() {
    }

    /** @param onTrust вызывается, когда пользователь подтвердил доверие к отпечатку из {@link AdminException#detail()} */
    public static void show(@NonNull Context ctx, @NonNull AdminException e, @NonNull Consumer<AdminException> onTrust) {
        switch (e.kind()) {
            case HOST_KEY_UNKNOWN:
                trust(ctx, R.string.admin_hostkey_unknown_title,
                        ctx.getString(R.string.admin_hostkey_unknown_message, e.detail()), R.string.action_trust, e, onTrust);
                return;
            case HOST_KEY_CHANGED:
                trust(ctx, R.string.admin_hostkey_changed_title,
                        ctx.getString(R.string.admin_hostkey_changed_message, e.detail()), R.string.action_trust_new, e, onTrust);
                return;
            case CERT_UNTRUSTED:
                trust(ctx, R.string.admin_cert_untrusted_title,
                        ctx.getString(R.string.admin_cert_untrusted_message, e.detail()), R.string.action_trust, e, onTrust);
                return;
            default:
                break;
        }
        String message = ctx.getString(messageRes(e.kind()));
        String detail = e.getMessage();
        if (detail != null && !detail.isEmpty()) {
            message = message + "\n\n" + detail;
        }
        new MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.admin_error_title)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    @StringRes
    private static int messageRes(@NonNull AdminException.Kind kind) {
        switch (kind) {
            case AUTH: return R.string.admin_err_auth;
            case NOT_FOUND: return R.string.admin_err_not_found;
            case CONFLICT: return R.string.admin_err_conflict;
            case INVALID: return R.string.admin_err_invalid;
            case NETWORK: return R.string.admin_err_network;
            case PROTOCOL: return R.string.admin_err_protocol;
            case NOT_CONFIGURED: return R.string.admin_err_not_configured;
            case SERVER:
            default: return R.string.admin_err_server;
        }
    }

    private static void trust(@NonNull Context ctx, @StringRes int title, @NonNull String message,
                              @StringRes int action, @NonNull AdminException e,
                              @NonNull Consumer<AdminException> onTrust) {
        new MaterialAlertDialogBuilder(ctx)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(action, (d, w) -> onTrust.accept(e))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
