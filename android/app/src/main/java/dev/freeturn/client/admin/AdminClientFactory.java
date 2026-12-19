package dev.freeturn.client.admin;

import androidx.annotation.NonNull;

import dev.freeturn.client.model.AdminSettings;
import dev.freeturn.client.model.ServerProfile;

/** Создаёт {@link AdminClient} под выбранный транспорт сервера. */
public final class AdminClientFactory {
    private AdminClientFactory() {
    }

    @NonNull
    public static AdminClient create(@NonNull ServerProfile server) throws AdminException {
        AdminSettings settings = server.admin();
        if (settings == null) {
            throw new AdminException(AdminException.Kind.NOT_CONFIGURED, "Administration is not configured");
        }
        switch (settings.transport()) {
            case REST:
                return new RestAdminClient(settings);
            case SSH:
            default:
                return new SshAdminClient(settings);
        }
    }
}
