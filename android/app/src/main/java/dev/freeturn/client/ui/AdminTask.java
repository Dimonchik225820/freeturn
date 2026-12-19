package dev.freeturn.client.ui;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import java.io.IOException;

import dev.freeturn.client.App;
import dev.freeturn.client.admin.AdminClient;
import dev.freeturn.client.admin.AdminClientFactory;
import dev.freeturn.client.admin.AdminException;
import dev.freeturn.client.model.AdminSettings;
import dev.freeturn.client.model.ServerProfile;

/** Выполнение административных операций вне главного потока с возвратом результата в UI и обработкой доверия. */
final class AdminTask {
    private AdminTask() {
    }

    interface Call<T> {
        T run(@NonNull AdminClient client) throws AdminException;
    }

    interface Callback<T> {
        void onSuccess(T value);

        void onError(@NonNull AdminException error);
    }

    static <T> void run(@NonNull AppCompatActivity activity, @NonNull App app, @NonNull ServerProfile server,
                        @NonNull Call<T> call, @NonNull Callback<T> callback) {
        app.io().execute(() -> {
            T result = null;
            AdminException failure = null;
            try (AdminClient client = AdminClientFactory.create(server)) {
                result = call.run(client);
            } catch (AdminException e) {
                failure = e;
            }
            final T value = result;
            final AdminException error = failure;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                if (error != null) {
                    callback.onError(error);
                } else {
                    callback.onSuccess(value);
                }
            });
        });
    }

    /**
     * Показывает ошибку; если пользователь доверился отпечатку, сохраняет его в профиле сервера и вызывает
     * {@code retry} уже с обновлёнными настройками.
     */
    static void showError(@NonNull AppCompatActivity activity, @NonNull App app, @NonNull String serverId,
                          @NonNull AdminException error, @Nullable Runnable retry) {
        AdminErrorDialog.show(activity, error, trusted -> app.io().execute(() -> {
            ServerProfile current = app.servers().get(serverId);
            AdminSettings updated = trust(current, trusted);
            if (current == null || updated == null) {
                return;
            }
            try {
                app.servers().save(current.toBuilder().admin(updated).build());
            } catch (IOException e) {
                return;
            }
            if (retry != null) {
                activity.runOnUiThread(retry);
            }
        }));
    }

    @Nullable
    private static AdminSettings trust(@Nullable ServerProfile profile, @NonNull AdminException e) {
        if (profile == null || profile.admin() == null) {
            return null;
        }
        AdminSettings.Builder b = profile.admin().toBuilder();
        switch (e.kind()) {
            case HOST_KEY_UNKNOWN:
            case HOST_KEY_CHANGED:
                return b.sshHostKey(e.detail()).build();
            case CERT_UNTRUSTED:
                return b.apiCertPin(e.detail()).build();
            default:
                return null;
        }
    }
}
