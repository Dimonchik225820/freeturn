package dev.freeturn.client.ui;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;

import dev.freeturn.client.model.ServerProfile;

/** Определение выбранного сервера с откатом на первый в списке. */
public final class ServerSelection {
    private ServerSelection() {
    }

    @Nullable
    public static ServerProfile resolve(@NonNull List<ServerProfile> all, @Nullable String selectedId) {
        if (all.isEmpty()) {
            return null;
        }
        if (selectedId != null) {
            for (ServerProfile p : all) {
                if (p.id().equals(selectedId)) {
                    return p;
                }
            }
        }
        return all.get(0);
    }
}
