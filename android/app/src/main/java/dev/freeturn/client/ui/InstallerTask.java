package dev.freeturn.client.ui;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import java.io.IOException;

import dev.freeturn.client.App;
import dev.freeturn.client.admin.AdminException;
import dev.freeturn.client.admin.InstallerClient;
import dev.freeturn.client.model.AdminSettings;

/** Выполнение команд установщика сервера по SSH вне главного потока с возвратом результата в UI. */
final class InstallerTask {
    private InstallerTask() {
    }

    interface Call<T> {
        T run(@NonNull InstallerClient client) throws AdminException;
    }

    static <T> void run(@NonNull AppCompatActivity activity, @NonNull App app, @NonNull AdminSettings ssh,
                        @Nullable String repo, @NonNull Call<T> call, @NonNull AdminTask.Callback<T> callback) {
        app.io().execute(() -> {
            T result = null;
            AdminException failure = null;
            try (InstallerClient client = InstallerClient.open(ssh, app.installerScript(), repo)) {
                result = call.run(client);
            } catch (AdminException e) {
                failure = e;
            } catch (IOException e) {
                failure = new AdminException(AdminException.Kind.SERVER, "Installer script is unavailable", null, e);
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
}
