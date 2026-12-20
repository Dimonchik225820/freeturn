package dev.freeturn.client.admin;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.zip.GZIPOutputStream;

import dev.freeturn.client.model.AdminSettings;
import dev.freeturn.client.util.Base64Url;

/**
 * Клиент JSON-RPC установщика сервера ({@code scripts/install.sh}, протокол 3) поверх SSH.
 *
 * <p>Скрипт каждый раз доставляется на сервер сжатым в самой команде, выполняется из временного файла и
 * удаляется, поэтому версии приложения и установщика всегда совпадают, а на сервере ничего заранее не нужно
 * (нужны только bash, base64 и gzip). Для не-root пользователя команда запускается через {@code sudo -n}.
 */
public final class InstallerClient implements Closeable {
    private static final int PROTO = 3;
    private static final long SHORT_TIMEOUT_MS = 60_000;
    private static final long INSTALL_TIMEOUT_MS = 20 * 60_000;
    private static final String CODE_NOT_INSTALLED = "not_installed";
    private static final java.util.regex.Pattern PATH = java.util.regex.Pattern.compile("^/[A-Za-z0-9._/-]+$");
    private static final java.util.regex.Pattern LISTEN =
            java.util.regex.Pattern.compile("^(\\[[0-9a-fA-F:]+\\]|[A-Za-z0-9.-]+):[0-9]{1,5}$");

    /** Что удалять при {@link #uninstall(Target)}. */
    public enum Target {
        FREETURN("freeturn"), WIREGUARD("wg"), ALL("all");

        private final String arg;

        Target(String arg) {
            this.arg = arg;
        }
    }

    public static final class Probe {
        public final boolean installed;
        public final boolean running;
        public final int euid;
        public final String arch;
        public final String version;
        @Nullable public final JSONObject config;

        Probe(boolean installed, boolean running, int euid, String arch, String version, @Nullable JSONObject config) {
            this.installed = installed;
            this.running = running;
            this.euid = euid;
            this.arch = arch;
            this.version = version;
            this.config = config;
        }
    }

    /** Состояние REST API управления клиентами на сервере. */
    public static final class ApiInfo {
        public final boolean enabled;
        public final String listen;
        public final boolean tls;
        public final String token;
        public final String certPin;
        /** Сервер был перезапущен установщиком (старые сессии разорваны). */
        public final boolean restarted;
        /** Сертификат выдан внешним центром (например Let's Encrypt): закрепление отпечатка не нужно. */
        public final boolean ownCert;

        ApiInfo(boolean enabled, String listen, boolean tls, String token, String certPin, boolean restarted,
                boolean ownCert) {
            this.enabled = enabled;
            this.listen = listen;
            this.tls = tls;
            this.token = token;
            this.certPin = certPin;
            this.restarted = restarted;
            this.ownCert = ownCert;
        }

        /** Порт из {@link #listen} либо -1. */
        public int port() {
            int i = listen.lastIndexOf(':');
            try {
                return i < 0 ? -1 : Integer.parseInt(listen.substring(i + 1));
            } catch (NumberFormatException e) {
                return -1;
            }
        }
    }

    public static final class ClientInfo {
        public final String name;
        public final String clientId;
        public final boolean owner;

        ClientInfo(String name, String clientId, boolean owner) {
            this.name = name;
            this.clientId = clientId;
            this.owner = owner;
        }
    }

    /** Клиент установщика вместе с его WireGuard-конфигом и ссылкой установщика. */
    public static final class ClientConfig {
        public final ClientInfo client;
        public final String wgConfig;
        public final String link;

        ClientConfig(ClientInfo client, String wgConfig, String link) {
            this.client = client;
            this.wgConfig = wgConfig;
            this.link = link;
        }
    }

    public static final class InstallResult {
        public final ClientConfig owner;
        public final String obfKey;
        public final boolean needsRestart;
        public final List<String> logs;

        InstallResult(ClientConfig owner, String obfKey, boolean needsRestart, List<String> logs) {
            this.owner = owner;
            this.obfKey = obfKey;
            this.needsRestart = needsRestart;
            this.logs = logs;
        }
    }

    private final SshExecutor executor;
    private final boolean useSudo;
    private final String scriptPayload;
    private final String repo;

    /** Открывает SSH-соединение лениво, при первой команде. */
    public static InstallerClient open(@NonNull AdminSettings ssh, @NonNull byte[] script, @Nullable String repo) {
        return new InstallerClient(new JschExecutor(ssh), ssh, script, repo);
    }

    InstallerClient(@NonNull SshExecutor executor, @NonNull AdminSettings ssh, @NonNull byte[] script,
                    @Nullable String repo) {
        this.executor = executor;
        this.useSudo = !"root".equals(ssh.sshUser());
        this.scriptPayload = pack(script);
        this.repo = repo == null ? "" : repo;
    }

    // ---- операции --------------------------------------------------------------------------------------------

    @NonNull
    public Probe probe() throws AdminException {
        JSONObject d = call("probe", Collections.emptyList(), SHORT_TIMEOUT_MS);
        return new Probe(d.optBoolean("installed"), d.optBoolean("running"), d.optInt("euid", -1),
                d.optString("arch"), d.optString("version"), d.optJSONObject("config"));
    }

    @NonNull
    public ApiInfo apiStatus() throws AdminException {
        return parseApi(call("api-status", Collections.emptyList(), SHORT_TIMEOUT_MS));
    }

    /**
     * Включает REST API: создаёт токен (и самоподписанный сертификат при {@code tls}), перезапускает службу.
     *
     * @param listen адрес {@code host:port}; вне loopback обязателен TLS
     */
    @NonNull
    public ApiInfo apiEnable(@NonNull String listen, boolean tls) throws AdminException {
        return apiEnable(listen, tls, null, null);
    }

    /**
     * То же, но с готовым сертификатом на сервере (например Let's Encrypt).
     *
     * @param certPath путь к цепочке PEM либо {@code null} для самоподписанного
     * @param keyPath  путь к приватному ключу PEM
     */
    @NonNull
    public ApiInfo apiEnable(@NonNull String listen, boolean tls, @Nullable String certPath,
                             @Nullable String keyPath) throws AdminException {
        if (!LISTEN.matcher(listen).matches()) {
            throw new AdminException(AdminException.Kind.INVALID, "api listen must be host:port");
        }
        List<String> args = new ArrayList<>(2);
        args.add("--api-listen=" + listen);
        args.add("--api-tls=" + (tls ? "1" : "0"));
        if (certPath != null && keyPath != null) {
            if (!PATH.matcher(certPath).matches() || !PATH.matcher(keyPath).matches()) {
                throw new AdminException(AdminException.Kind.INVALID, "certificate path contains forbidden characters");
            }
            args.add("--api-cert=" + certPath);
            args.add("--api-key=" + keyPath);
        }
        return parseApi(call("api-enable", args, SHORT_TIMEOUT_MS * 2));
    }

    @NonNull
    public ApiInfo apiDisable() throws AdminException {
        return parseApi(call("api-disable", Collections.emptyList(), SHORT_TIMEOUT_MS * 2));
    }

    @NonNull
    private static ApiInfo parseApi(@NonNull JSONObject d) {
        return new ApiInfo(d.optBoolean("enabled"), d.optString("listen"), d.optBoolean("tls"),
                d.optString("token"), d.optString("cert_pin"), d.optBoolean("restarted"), d.optBoolean("own_cert"));
    }

    @NonNull
    public InstallResult install(@NonNull InstallOptions options) throws AdminException {
        List<String> args;
        try {
            args = options.toArgs();
        } catch (IllegalArgumentException e) {
            throw new AdminException(AdminException.Kind.INVALID, e.getMessage());
        }
        RpcResponse r = run("apply", args, INSTALL_TIMEOUT_MS, options.repo());
        JSONObject d = r.data;
        JSONObject owner = d.optJSONObject("owner");
        if (owner == null) {
            throw new AdminException(AdminException.Kind.PROTOCOL, "Installer returned no owner client");
        }
        ClientInfo info = new ClientInfo("owner", owner.optString("client_id"), true);
        ClientConfig cfg = new ClientConfig(info, decodeBase64(owner.optString("conf_b64")), owner.optString("link"));
        return new InstallResult(cfg, d.optString("obf_key"), d.optBoolean("needs_restart"), r.logs);
    }

    /** Обновляет бинарник сервера до свежего релиза, сохраняя текущие настройки. */
    public void update() throws AdminException {
        run("apply", Collections.singletonList("--update"), INSTALL_TIMEOUT_MS, repo);
    }

    public void restart() throws AdminException {
        call("restart", Collections.emptyList(), SHORT_TIMEOUT_MS);
    }

    public void stop() throws AdminException {
        call("stop", Collections.emptyList(), SHORT_TIMEOUT_MS);
    }

    public void uninstall(@NonNull Target target) throws AdminException {
        call("uninstall", Collections.singletonList("--target=" + target.arg), INSTALL_TIMEOUT_MS);
    }

    @NonNull
    public List<String> logs(int tail) throws AdminException {
        int n = Math.max(1, Math.min(tail, 5000));
        JSONArray lines = call("logs", Collections.singletonList("--tail=" + n), SHORT_TIMEOUT_MS).optJSONArray("lines");
        List<String> out = new ArrayList<>();
        for (int i = 0; lines != null && i < lines.length(); i++) {
            out.add(lines.optString(i));
        }
        return out;
    }

    @NonNull
    public List<ClientInfo> clientList() throws AdminException {
        JSONArray arr = call("client-list", Collections.emptyList(), SHORT_TIMEOUT_MS).optJSONArray("clients");
        List<ClientInfo> out = new ArrayList<>();
        for (int i = 0; arr != null && i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null) {
                out.add(parseClient(o));
            }
        }
        return out;
    }

    /** Создаёт клиента (идентификатор и WireGuard-пир). Имя: {@code [A-Za-z0-9][A-Za-z0-9._-]{0,31}}. */
    @NonNull
    public ClientConfig clientAdd(@NonNull String name) throws AdminException {
        requireValidName(name);
        return parseClientConfig(call("client-add", Collections.singletonList("--name=" + name), SHORT_TIMEOUT_MS));
    }

    @NonNull
    public ClientConfig clientConf(@NonNull String name) throws AdminException {
        requireValidName(name);
        return parseClientConfig(call("client-conf", Collections.singletonList("--name=" + name), SHORT_TIMEOUT_MS));
    }

    public void clientRemove(@NonNull String name) throws AdminException {
        requireValidName(name);
        call("client-remove", Collections.singletonList("--name=" + name), SHORT_TIMEOUT_MS);
    }

    /** Ищет клиента установщика по идентификатору; {@code null}, если клиент создан не установщиком. */
    @Nullable
    public ClientInfo findByClientId(@NonNull String clientId) throws AdminException {
        for (ClientInfo c : clientList()) {
            if (c.clientId.equalsIgnoreCase(clientId)) {
                return c;
            }
        }
        return null;
    }

    public static boolean isValidName(@Nullable String name) {
        return name != null && name.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,31}");
    }

    @Override
    public void close() {
        executor.close();
    }

    // ---- транспорт -------------------------------------------------------------------------------------------

    private static void requireValidName(@NonNull String name) throws AdminException {
        if (!isValidName(name)) {
            throw new AdminException(AdminException.Kind.INVALID, "Invalid client name");
        }
    }

    @NonNull
    private JSONObject call(@NonNull String rpc, @NonNull List<String> args, long timeoutMs) throws AdminException {
        return run(rpc, args, timeoutMs, repo).data;
    }

    @NonNull
    private RpcResponse run(@NonNull String rpc, @NonNull List<String> args, long timeoutMs, @Nullable String repoOverride)
            throws AdminException {
        String effectiveRepo = repoOverride == null || repoOverride.isEmpty() ? repo : repoOverride;
        SshExecutor.Result r = executor.exec(command(rpc, args, effectiveRepo), timeoutMs);
        RpcResponse response = RpcResponse.parse(r);
        if (!response.ok) {
            AdminException.Kind kind = CODE_NOT_INSTALLED.equals(response.code)
                    ? AdminException.Kind.NOT_FOUND : AdminException.Kind.SERVER;
            String where = response.stage.isEmpty() ? "" : " [" + response.stage + "]";
            throw new AdminException(kind, response.message + where, response.code, null);
        }
        return response;
    }

    @NonNull
    String command(@NonNull String rpc, @NonNull List<String> args, @NonNull String repoName) {
        StringBuilder sb = new StringBuilder(scriptPayload.length() + 256);
        sb.append("f=$(mktemp /tmp/freeturn.XXXXXX) || exit 70; trap 'rm -f \"$f\"' EXIT; ")
                .append("printf %s ").append(ShellQuote.quote(scriptPayload))
                .append(" | base64 -d | gzip -dc > \"$f\" || exit 71; ");
        if (useSudo) {
            sb.append("sudo -n ");
        }
        sb.append("env ");
        if (!repoName.isEmpty()) {
            sb.append("FT_REPO=").append(ShellQuote.quote(repoName)).append(' ');
        }
        sb.append("bash \"$f\" ").append(rpc);
        for (String a : args) {
            sb.append(' ').append(ShellQuote.quote(a));
        }
        return sb.toString();
    }

    @NonNull
    private static String pack(@NonNull byte[] script) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(script.length / 3 + 64);
            try (GZIPOutputStream gz = new GZIPOutputStream(bos)) {
                gz.write(script);
            }
            // java.util.Base64 появился только в API 26; стандартный алфавит с «=» получаем из url-safe.
            StringBuilder b64 = new StringBuilder(Base64Url.encode(bos.toByteArray()).replace('-', '+').replace('_', '/'));
            while (b64.length() % 4 != 0) {
                b64.append('=');
            }
            return b64.toString();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- разбор ответа ---------------------------------------------------------------------------------------

    private static ClientInfo parseClient(@NonNull JSONObject o) {
        return new ClientInfo(o.optString("name"), o.optString("client_id"), o.optBoolean("self"));
    }

    @NonNull
    private static ClientConfig parseClientConfig(@NonNull JSONObject d) throws AdminException {
        JSONObject c = d.optJSONObject("client");
        if (c == null) {
            throw new AdminException(AdminException.Kind.PROTOCOL, "Installer returned no client");
        }
        return new ClientConfig(parseClient(c), decodeBase64(d.optString("conf_b64")), d.optString("link"));
    }

    @NonNull
    static String decodeBase64(@NonNull String standard) throws AdminException {
        if (standard.isEmpty()) {
            return "";
        }
        try {
            String url = standard.replace('+', '-').replace('/', '_').replace("=", "");
            return new String(Base64Url.decode(url), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new AdminException(AdminException.Kind.PROTOCOL, "Installer returned malformed base64", null, e);
        }
    }

    private static final class RpcResponse {
        final boolean ok;
        final JSONObject data;
        final List<String> logs;
        final String code;
        final String message;
        final String stage;

        private RpcResponse(boolean ok, JSONObject data, List<String> logs, String code, String message, String stage) {
            this.ok = ok;
            this.data = data;
            this.logs = logs;
            this.code = code;
            this.message = message;
            this.stage = stage;
        }

        static RpcResponse parse(@NonNull SshExecutor.Result r) throws AdminException {
            String line = lastJsonLine(r.stdout);
            if (line == null) {
                throw new AdminException(AdminException.Kind.SERVER, describeFailure(r));
            }
            try {
                JSONObject o = new JSONObject(line);
                if (o.optInt("proto", -1) != PROTO) {
                    throw new AdminException(AdminException.Kind.PROTOCOL,
                            "Unsupported installer protocol " + o.optInt("proto", -1));
                }
                List<String> logs = new ArrayList<>();
                JSONArray arr = o.optJSONArray("logs");
                for (int i = 0; arr != null && i < arr.length(); i++) {
                    logs.add(arr.optString(i));
                }
                boolean ok = "ok".equals(o.optString("result"));
                JSONObject data = o.optJSONObject("data");
                return new RpcResponse(ok, data == null ? new JSONObject() : data, logs, o.optString("code"),
                        o.optString("msg"), o.optString("stage"));
            } catch (JSONException e) {
                throw new AdminException(AdminException.Kind.PROTOCOL, "Malformed installer response", null, e);
            }
        }

        @Nullable
        private static String lastJsonLine(@NonNull String stdout) {
            String[] lines = stdout.split("\\r?\\n");
            for (int i = lines.length - 1; i >= 0; i--) {
                String l = lines[i].trim();
                if (l.startsWith("{") && l.endsWith("}")) {
                    return l;
                }
            }
            return null;
        }

        private static String describeFailure(@NonNull SshExecutor.Result r) {
            String err = r.stderr.trim();
            if (err.contains("sudo")) {
                return "sudo without a password is required for a non-root user: " + firstLine(err);
            }
            if (r.exitCode == 71 || err.contains("gzip") || err.contains("base64")) {
                return "The server lacks gzip or base64: " + firstLine(err);
            }
            return err.isEmpty() ? "Installer exited with code " + r.exitCode : firstLine(err);
        }

        private static String firstLine(@NonNull String s) {
            int nl = s.indexOf('\n');
            String line = nl < 0 ? s : s.substring(0, nl);
            return line.length() > 300 ? line.substring(0, 300) : line;
        }
    }
}
