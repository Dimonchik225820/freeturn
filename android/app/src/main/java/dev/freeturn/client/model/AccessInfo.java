package dev.freeturn.client.model;

import androidx.annotation.Nullable;

/** Что известно о доступе клиента: профиль подписки и/или отказ сервера. */
public final class AccessInfo {
    public static final AccessInfo NONE = new AccessInfo(null, null);

    @Nullable
    private final AccessProfile profile;
    @Nullable
    private final DenialReason denial;

    public AccessInfo(@Nullable AccessProfile profile, @Nullable DenialReason denial) {
        this.profile = profile;
        this.denial = denial;
    }

    @Nullable
    public AccessProfile profile() {
        return profile;
    }

    @Nullable
    public DenialReason denial() {
        return denial;
    }

    public boolean isEmpty() {
        return profile == null && denial == null;
    }

    public boolean isDenied() {
        return denial != null;
    }
}
