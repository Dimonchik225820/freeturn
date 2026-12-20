package dev.freeturn.client.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Сериализация {@link ServerProfile} в JSON для хранилища и ссылок-приглашений. */
public final class ServerProfileCodec {
    private ServerProfileCodec() {
    }

    /**
     * @param includeAdmin false для ссылок-приглашений: админ-секреты наружу не отдаются никогда
     */
    @NonNull
    public static JSONObject toJson(@NonNull ServerProfile p, boolean includeAdmin) {
        try {
            JSONObject o = new JSONObject();
            o.put("id", p.id());
            o.put("name", p.name());
            o.put("peer", p.peer());
            o.put("clientId", p.clientId());
            JSONArray links = new JSONArray();
            for (String l : p.vkLinks()) {
                links.put(l);
            }
            o.put("vkLinks", links);
            o.put("tunnel", p.tunnelMode().wire());
            o.put("wg", p.wgConfig());
            o.put("mtu", p.mtu());
            o.put("streams", p.streams());
            o.put("obfProfile", p.obfProfile());
            o.put("obfKey", p.obfKey());
            AdminSettings a = p.admin();
            if (includeAdmin && a != null) {
                o.put("admin", adminToJson(a));
            }
            return o;
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Восстанавливает профиль; отсутствующие поля получают значения по умолчанию. */
    @NonNull
    public static ServerProfile fromJson(@NonNull JSONObject o, boolean keepId) {
        String id = o.optString("id");
        ServerProfile.Builder b = keepId && !id.isEmpty() ? ServerProfile.builder(id) : ServerProfile.builder();
        List<String> links = new ArrayList<>();
        JSONArray arr = o.optJSONArray("vkLinks");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                String l = arr.optString(i, "").trim();
                if (!l.isEmpty()) {
                    links.add(l);
                }
            }
        }
        b.name(o.optString("name")).peer(o.optString("peer")).clientId(o.optString("clientId"))
                .vkLinks(links).tunnelMode(TunnelMode.fromWire(o.optString("tunnel")))
                .wgConfig(o.optString("wg")).mtu(o.optInt("mtu", ServerProfile.DEFAULT_MTU))
                .streams(o.optInt("streams", ServerProfile.DEFAULT_STREAMS))
                .obfProfile(o.optString("obfProfile")).obfKey(o.optString("obfKey"));
        JSONObject admin = o.optJSONObject("admin");
        if (admin != null) {
            b.admin(adminFromJson(admin));
        }
        return b.build();
    }

    @NonNull
    private static JSONObject adminToJson(@NonNull AdminSettings a) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("transport", a.transport().name());
        o.put("sshHost", a.sshHost());
        o.put("sshPort", a.sshPort());
        o.put("sshUser", a.sshUser());
        o.put("sshAuth", a.sshAuth().name());
        o.put("sshPassword", a.sshPassword());
        o.put("sshKey", a.sshPrivateKey());
        o.put("sshPassphrase", a.sshPassphrase());
        o.put("sshHostKey", a.sshHostKey());
        o.put("binary", a.remoteBinary());
        o.put("clientsFile", a.clientsFile());
        o.put("apiUrl", a.apiUrl());
        o.put("apiToken", a.apiToken());
        o.put("apiPin", a.apiCertPin());
        o.put("managed", a.managed());
        return o;
    }

    @NonNull
    private static AdminSettings adminFromJson(@NonNull JSONObject o) {
        return AdminSettings.builder()
                .transport(enumOf(AdminSettings.Transport.class, o.optString("transport"), AdminSettings.Transport.SSH))
                .sshHost(o.optString("sshHost"))
                .sshPort(o.optInt("sshPort", AdminSettings.DEFAULT_SSH_PORT))
                .sshUser(o.optString("sshUser", "root"))
                .sshAuth(enumOf(AdminSettings.SshAuth.class, o.optString("sshAuth"), AdminSettings.SshAuth.KEY))
                .sshPassword(o.optString("sshPassword"))
                .sshPrivateKey(o.optString("sshKey"))
                .sshPassphrase(o.optString("sshPassphrase"))
                .sshHostKey(o.optString("sshHostKey"))
                .remoteBinary(o.optString("binary", AdminSettings.DEFAULT_BINARY))
                .clientsFile(o.optString("clientsFile", AdminSettings.DEFAULT_CLIENTS_FILE))
                .apiUrl(o.optString("apiUrl"))
                .apiToken(o.optString("apiToken"))
                .apiCertPin(o.optString("apiPin"))
                .managed(o.optBoolean("managed", false))
                .build();
    }

    private static <E extends Enum<E>> E enumOf(Class<E> type, @Nullable String name, E fallback) {
        if (name != null) {
            for (E e : type.getEnumConstants()) {
                if (e.name().equalsIgnoreCase(name)) {
                    return e;
                }
            }
        }
        return fallback;
    }
}
