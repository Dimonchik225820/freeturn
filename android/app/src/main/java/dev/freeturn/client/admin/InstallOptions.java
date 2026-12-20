package dev.freeturn.client.admin;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Параметры установки сервера для {@code install.sh apply}. Все значения проверяются здесь так же строго, как в
 * самом установщике, чтобы ошибка ввода не стоила минуты SSH-сессии.
 */
public final class InstallOptions {
    public enum Backend {
        /** Установщик создаёт собственный WireGuard-интерфейс и пиры клиентов. */
        NEW("new"),
        /** Существующий VPN по адресу {@code connect}. */
        EXTERNAL("external");

        final String arg;

        Backend(String arg) {
            this.arg = arg;
        }
    }

    public static final String DEFAULT_OBF_PROFILE = "rtpopus3";
    public static final int DEFAULT_LISTEN_PORT = 56000;

    private static final Pattern HOST = Pattern.compile("^[a-zA-Z0-9.-]{1,253}$|^[0-9a-fA-F:]{2,39}$");
    private static final Pattern HOST_PORT =
            Pattern.compile("^(\\[[0-9a-fA-F:]{2,39}\\]|[a-zA-Z0-9.-]{1,253}):([0-9]{1,5})$");
    private static final Pattern HEX64 = Pattern.compile("^[0-9a-fA-F]{64}$");
    private static final Pattern VERSION = Pattern.compile("^(latest|v[0-9]+\\.[0-9]+\\.[0-9]+(-[0-9A-Za-z.]+)?)$");
    private static final Pattern REPO = Pattern.compile("^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$");
    private static final List<String> OBF_PROFILES = java.util.Arrays.asList("rtpopus3", "rtpopus2", "rtpopus", "none");

    private final Backend backend;
    private final String connect;
    private final String host;
    private final int listenPort;
    private final String obfProfile;
    private final String obfKey;
    private final String version;
    private final String repo;
    private final boolean update;

    private InstallOptions(Builder b) {
        backend = b.backend;
        connect = b.connect;
        host = b.host;
        listenPort = b.listenPort;
        obfProfile = b.obfProfile;
        obfKey = b.obfKey;
        version = b.version;
        repo = b.repo;
        update = b.update;
    }

    public Backend backend() { return backend; }
    public String host() { return host; }
    public int listenPort() { return listenPort; }
    public String repo() { return repo; }

    /** Аргументы установщика; метод запуска всегда systemd (Docker-образов форка нет). */
    @NonNull
    List<String> toArgs() {
        validate();
        List<String> a = new ArrayList<>();
        a.add("--method=systemd");
        a.add("--backend=" + backend.arg);
        if (backend == Backend.EXTERNAL) {
            a.add("--connect=" + connect);
        }
        a.add("--host=" + host);
        a.add("--listen-port=" + listenPort);
        a.add("--obf-profile=" + obfProfile);
        if (!obfKey.isEmpty() && !"none".equals(obfProfile)) {
            a.add("--obf-key=" + obfKey);
        }
        a.add("--version=" + version);
        if (update) {
            a.add("--update");
        }
        return a;
    }

    /** @throws IllegalArgumentException если какое-либо значение не пройдёт проверку установщика */
    public void validate() {
        require(HOST.matcher(host).matches(), "host");
        require(listenPort > 0 && listenPort < 65536, "listen port");
        require(OBF_PROFILES.contains(obfProfile), "obfuscation profile");
        require(obfKey.isEmpty() || HEX64.matcher(obfKey).matches(), "obfuscation key");
        require(VERSION.matcher(version).matches(), "version");
        if (backend == Backend.EXTERNAL) {
            java.util.regex.Matcher m = HOST_PORT.matcher(connect);
            require(m.matches() && Integer.parseInt(m.group(2)) > 0 && Integer.parseInt(m.group(2)) < 65536, "connect");
        }
        require(repo.isEmpty() || REPO.matcher(repo).matches(), "repository");
    }

    private static void require(boolean ok, String what) {
        if (!ok) {
            throw new IllegalArgumentException("invalid " + what);
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private Backend backend = Backend.NEW;
        private String connect = "";
        private String host = "";
        private int listenPort = DEFAULT_LISTEN_PORT;
        private String obfProfile = DEFAULT_OBF_PROFILE;
        private String obfKey = "";
        private String version = "latest";
        private String repo = "";
        private boolean update;

        public Builder backend(@NonNull Backend v) { backend = v; return this; }
        public Builder connect(@Nullable String v) { connect = v == null ? "" : v.trim(); return this; }
        public Builder host(@Nullable String v) { host = v == null ? "" : v.trim(); return this; }
        public Builder listenPort(int v) { listenPort = v; return this; }
        public Builder obfProfile(@Nullable String v) { obfProfile = v == null || v.isEmpty() ? "none" : v.trim(); return this; }
        public Builder obfKey(@Nullable String v) { obfKey = v == null ? "" : v.trim(); return this; }
        public Builder version(@Nullable String v) { version = v == null || v.trim().isEmpty() ? "latest" : v.trim(); return this; }
        public Builder repo(@Nullable String v) { repo = v == null ? "" : v.trim(); return this; }
        public Builder update(boolean v) { update = v; return this; }

        public InstallOptions build() {
            return new InstallOptions(this);
        }
    }
}
