package dev.freeturn.client.ui;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.view.LayoutInflater;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.IOException;

import dev.freeturn.client.App;
import dev.freeturn.client.R;
import dev.freeturn.client.databinding.DialogInputBinding;
import dev.freeturn.client.model.ServerProfile;
import dev.freeturn.client.share.ShareLink;

/** Импорт сервера по ссылке {@code freeturn://}: ввод, подтверждение и сохранение. */
public final class ImportFlow {
    private ImportFlow() {
    }

    /** Показывает диалог ввода ссылки, подставляя её из буфера обмена, если она там есть. */
    public static void promptForLink(@NonNull AppCompatActivity activity) {
        DialogInputBinding b = DialogInputBinding.inflate(LayoutInflater.from(activity));
        b.inputLayout.setHint(activity.getString(R.string.import_hint));
        String clip = clipboardText(activity);
        if (ShareLink.looksLikeLink(clip)) {
            b.input.setText(clip);
        }
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.import_title)
                .setView(b.getRoot())
                .setPositiveButton(R.string.action_import, (d, w) -> {
                    CharSequence text = b.input.getText();
                    confirm(activity, text == null ? "" : text.toString().trim());
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Разбирает ссылку и просит подтверждения; ошибки показываются пользователю. */
    public static void confirm(@NonNull AppCompatActivity activity, @Nullable String link) {
        if (link == null || link.isEmpty()) {
            return;
        }
        final ServerProfile profile;
        try {
            profile = ShareLink.decode(link);
        } catch (ShareLink.ParseException e) {
            new MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.import_failed_title)
                    .setMessage(R.string.import_failed_message)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.import_confirm_title)
                .setMessage(activity.getString(R.string.import_confirm_message, profile.displayName(), profile.peer()))
                .setPositiveButton(R.string.action_import, (d, w) -> save(activity, profile))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private static void save(@NonNull Activity activity, @NonNull ServerProfile profile) {
        App app = App.of(activity);
        app.io().execute(() -> {
            boolean first = app.servers().getAll().isEmpty();
            try {
                app.servers().save(profile);
                if (first || app.servers().get(app.settings().selectedServerId()) == null) {
                    app.settings().setSelectedServerId(profile.id());
                }
                activity.runOnUiThread(() -> Toast.makeText(activity, R.string.import_done, Toast.LENGTH_SHORT).show());
            } catch (IOException e) {
                activity.runOnUiThread(() -> Toast.makeText(activity, R.string.error_save_failed, Toast.LENGTH_LONG).show());
            }
        });
    }

    @Nullable
    private static String clipboardText(@NonNull Context ctx) {
        ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip()) {
            return null;
        }
        ClipData clip = cm.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) {
            return null;
        }
        CharSequence text = clip.getItemAt(0).coerceToText(ctx);
        return text == null ? null : text.toString().trim();
    }
}
