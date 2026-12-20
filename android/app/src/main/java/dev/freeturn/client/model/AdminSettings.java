package dev.freeturn.client.model;

import androidx.annotation.NonNull;

/**
 * Параметры административного доступа к серверу. Транспорт один из двух: SSH (команды
 * `server clients ... --json`) либо REST API с токеном. Пустые поля нерелевантного транспорта игнорируются.
 */
public final class AdminSettings {
    public static final String DEFAULT_BINARY = "/opt/free-turn-proxy/server";
    public static final String DEFAULT_CLIENTS_FILE = "/opt/free-turn-proxy/auth/clients.json";
    public static final int DEFAULT_SSH_PORT = 22;

    public enum Transport { SSH, REST }

    public enum SshAuth { PASSWORD, KEY }

    private final Transport transport;

    private final String sshHost;
    private final int sshPort;
    private final String sshUser;
    private final SshAuth sshAuth;
    private final String sshPassword;
    private final String sshPrivateKey;
    private final String sshPassphrase;
    private final String sshHostKey;
    private final String remoteBinary;
    private final String clientsFile;

    private final String apiUrl;
    private final String apiToken;
    private final String apiCertPin;
    private final boolean managed;

    private AdminSettings(Builder b) {
        transport = b.transport;
        sshHost = b.sshHost;
        sshPort = b.sshPort;
        sshUser = b.sshUser;
        sshAuth = b.sshAuth;
        sshPassword = b.sshPassword;
        sshPrivateKey = b.sshPrivateKey;
        sshPassphrase = b.sshPassphrase;
        sshHostKey = b.sshHostKey;
        remoteBinary = b.remoteBinary;
        clientsFile = b.clientsFile;
        apiUrl = b.apiUrl;
        apiToken = b.apiToken;
        apiCertPin = b.apiCertPin;
        managed = b.managed;
    }

    public Transport transport() { return transport; }
    public String sshHost() { return sshHost; }
    public int sshPort() { return sshPort; }
    public String sshUser() { return sshUser; }
    public SshAuth sshAuth() { return sshAuth; }
    public String sshPassword() { return sshPassword; }
    public String sshPrivateKey() { return sshPrivateKey; }
    public String sshPassphrase() { return sshPassphrase; }
    /** Закреплённый отпечаток ключа хоста (SHA256:...); пусто - ещё не доверяли. */
    public String sshHostKey() { return sshHostKey; }
    public String remoteBinary() { return remoteBinary; }
    public String clientsFile() { return clientsFile; }
    public String apiUrl() { return apiUrl; }
    public String apiToken() { return apiToken; }
    /** Закреплённый SHA-256 сертификата API (hex); пусто - только системные корни. */
    public String apiCertPin() { return apiCertPin; }
    /**
     * Сервер установлен приложением через scripts/install.sh: клиенты (WireGuard-пиры) создаются и удаляются
     * установщиком, а лимиты накладываются поверх через {@code server clients}.
     */
    public boolean managed() { return managed; }

    @NonNull
    public Builder toBuilder() {
        return new Builder()
                .transport(transport).sshHost(sshHost).sshPort(sshPort).sshUser(sshUser).sshAuth(sshAuth)
                .sshPassword(sshPassword).sshPrivateKey(sshPrivateKey).sshPassphrase(sshPassphrase)
                .sshHostKey(sshHostKey).remoteBinary(remoteBinary).clientsFile(clientsFile)
                .apiUrl(apiUrl).apiToken(apiToken).apiCertPin(apiCertPin).managed(managed);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private Transport transport = Transport.SSH;
        private String sshHost = "";
        private int sshPort = DEFAULT_SSH_PORT;
        private String sshUser = "root";
        private SshAuth sshAuth = SshAuth.KEY;
        private String sshPassword = "";
        private String sshPrivateKey = "";
        private String sshPassphrase = "";
        private String sshHostKey = "";
        private String remoteBinary = DEFAULT_BINARY;
        private String clientsFile = DEFAULT_CLIENTS_FILE;
        private String apiUrl = "";
        private String apiToken = "";
        private String apiCertPin = "";
        private boolean managed;

        public Builder transport(Transport v) { transport = v; return this; }
        public Builder sshHost(String v) { sshHost = v; return this; }
        public Builder sshPort(int v) { sshPort = v; return this; }
        public Builder sshUser(String v) { sshUser = v; return this; }
        public Builder sshAuth(SshAuth v) { sshAuth = v; return this; }
        public Builder sshPassword(String v) { sshPassword = v; return this; }
        public Builder sshPrivateKey(String v) { sshPrivateKey = v; return this; }
        public Builder sshPassphrase(String v) { sshPassphrase = v; return this; }
        public Builder sshHostKey(String v) { sshHostKey = v; return this; }
        public Builder remoteBinary(String v) { remoteBinary = v; return this; }
        public Builder clientsFile(String v) { clientsFile = v; return this; }
        public Builder apiUrl(String v) { apiUrl = v; return this; }
        public Builder apiToken(String v) { apiToken = v; return this; }
        public Builder apiCertPin(String v) { apiCertPin = v; return this; }
        public Builder managed(boolean v) { managed = v; return this; }

        public AdminSettings build() {
            return new AdminSettings(this);
        }
    }
}
