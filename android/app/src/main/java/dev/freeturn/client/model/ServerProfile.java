package dev.freeturn.client.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/** Сохранённый сервер: всё, что нужно ядру для подключения, плюс необязательный админ-доступ. */
public final class ServerProfile {
    public static final int DEFAULT_MTU = 1280;
    public static final int DEFAULT_STREAMS = 12;
    public static final int MAX_STREAMS = 64;

    private final String id;
    private final String name;
    private final String peer;
    private final String clientId;
    private final List<String> vkLinks;
    private final TunnelMode tunnelMode;
    private final String wgConfig;
    private final int mtu;
    private final int streams;
    private final String obfProfile;
    private final String obfKey;
    @Nullable private final AdminSettings admin;

    private ServerProfile(Builder b) {
        id = b.id;
        name = b.name;
        peer = b.peer;
        clientId = b.clientId;
        vkLinks = Collections.unmodifiableList(new ArrayList<>(b.vkLinks));
        tunnelMode = b.tunnelMode;
        wgConfig = b.wgConfig;
        mtu = b.mtu;
        streams = b.streams;
        obfProfile = b.obfProfile;
        obfKey = b.obfKey;
        admin = b.admin;
    }

    public String id() { return id; }
    public String name() { return name; }
    /** Адрес серверного listener'а `host:port`. */
    public String peer() { return peer; }
    /** ID клиента (32 hex); у каждого пользователя свой. */
    public String clientId() { return clientId; }
    /** Ссылки на звонки VK, через которые поднимаются TURN-аллокации. */
    public List<String> vkLinks() { return vkLinks; }
    public TunnelMode tunnelMode() { return tunnelMode; }
    /** Текст wg-quick конфигурации. */
    public String wgConfig() { return wgConfig; }
    public int mtu() { return mtu; }
    public int streams() { return streams; }
    /** Профиль обфускации; пусто - по умолчанию ядра. */
    public String obfProfile() { return obfProfile; }
    /** Ключ обфускации (64 hex); пусто - по умолчанию ядра. */
    public String obfKey() { return obfKey; }
    @Nullable public AdminSettings admin() { return admin; }

    public boolean hasAdmin() {
        return admin != null;
    }

    /** Отображаемое имя: заданное, иначе адрес сервера. */
    @NonNull
    public String displayName() {
        return name.isEmpty() ? peer : name;
    }

    @NonNull
    public Builder toBuilder() {
        return new Builder(id).name(name).peer(peer).clientId(clientId).vkLinks(vkLinks)
                .tunnelMode(tunnelMode).wgConfig(wgConfig).mtu(mtu).streams(streams)
                .obfProfile(obfProfile).obfKey(obfKey).admin(admin);
    }

    /** Новый сервер с случайным идентификатором. */
    @NonNull
    public static Builder builder() {
        return new Builder(UUID.randomUUID().toString());
    }

    /** Сервер с заданным идентификатором (восстановление из хранилища). */
    @NonNull
    public static Builder builder(@NonNull String id) {
        return new Builder(id);
    }

    public static final class Builder {
        private final String id;
        private String name = "";
        private String peer = "";
        private String clientId = "";
        private List<String> vkLinks = Collections.emptyList();
        private TunnelMode tunnelMode = TunnelMode.WG;
        private String wgConfig = "";
        private int mtu = DEFAULT_MTU;
        private int streams = DEFAULT_STREAMS;
        private String obfProfile = "";
        private String obfKey = "";
        private AdminSettings admin;

        private Builder(String id) {
            this.id = id;
        }

        public Builder name(String v) { name = v == null ? "" : v.trim(); return this; }
        public Builder peer(String v) { peer = v == null ? "" : v.trim(); return this; }
        public Builder clientId(String v) { clientId = v == null ? "" : v.trim(); return this; }
        public Builder vkLinks(List<String> v) { vkLinks = v; return this; }
        public Builder tunnelMode(TunnelMode v) { tunnelMode = v; return this; }
        public Builder wgConfig(String v) { wgConfig = v == null ? "" : v.trim(); return this; }
        public Builder mtu(int v) { mtu = v; return this; }
        public Builder streams(int v) { streams = v; return this; }
        public Builder obfProfile(String v) { obfProfile = v == null ? "" : v.trim(); return this; }
        public Builder obfKey(String v) { obfKey = v == null ? "" : v.trim(); return this; }
        public Builder admin(@Nullable AdminSettings v) { admin = v; return this; }

        public ServerProfile build() {
            return new ServerProfile(this);
        }
    }
}
