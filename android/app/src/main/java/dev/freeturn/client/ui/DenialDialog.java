package dev.freeturn.client.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import dev.freeturn.client.R;
import dev.freeturn.client.model.AccessInfo;
import dev.freeturn.client.model.DenialReason;

/** Диалог «Подписка закончилась» и других отказов сервера. */
public final class DenialDialog {
    private DenialDialog() {
    }

    public static void show(@NonNull Context ctx, @NonNull AccessInfo info, @Nullable String clientId) {
        DenialReason reason = info.denial() == null ? DenialReason.UNKNOWN : info.denial();
        MaterialAlertDialogBuilder b = new MaterialAlertDialogBuilder(ctx)
                .setTitle(AccessTexts.title(ctx, reason))
                .setMessage(AccessTexts.message(ctx, reason, info.profile()))
                .setPositiveButton(android.R.string.ok, null);
        if (clientId != null && !clientId.isEmpty() && reason != DenialReason.DISABLED) {
            b.setNeutralButton(R.string.action_copy_client_id, (d, w) -> {
                ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("client id", clientId));
                    Toast.makeText(ctx, R.string.toast_copied, Toast.LENGTH_SHORT).show();
                }
            });
        }
        b.show();
    }
}
