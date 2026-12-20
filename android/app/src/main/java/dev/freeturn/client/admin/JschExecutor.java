package dev.freeturn.client.admin;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.HostKey;
import com.jcraft.jsch.HostKeyRepository;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.UserInfo;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Properties;

import dev.freeturn.client.model.AdminSettings;
import dev.freeturn.client.util.Base64Url;

/**
 * SSH-исполнитель на JSch. Одно соединение переиспользуется между командами и пересоздаётся при обрыве.
 * Ключ хоста проверяется до отправки учётных данных: неизвестный или изменившийся ключ обрывает соединение
 * с {@link AdminException.Kind#HOST_KEY_UNKNOWN} / {@link AdminException.Kind#HOST_KEY_CHANGED}.
 */
final class JschExecutor implements SshExecutor {
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int KEEPALIVE_MS = 15_000;
    private static final long EXEC_TIMEOUT_MS = 30_000;
    private static final int MAX_OUTPUT_BYTES = 4 * 1024 * 1024;

    private final AdminSettings settings;
    @Nullable
    private Session session;

    JschExecutor(@NonNull AdminSettings settings) {
        this.settings = settings;
    }

    @NonNull
    @Override
    public Result exec(@NonNull String command) throws AdminException {
        return exec(command, EXEC_TIMEOUT_MS);
    }

    @NonNull
    @Override
    public synchronized Result exec(@NonNull String command, long timeoutMs) throws AdminException {
        ensureConnected();
        ChannelExec channel = null;
        try {
            channel = (ChannelExec) session.openChannel("exec");
            channel.setCommand(command.getBytes(StandardCharsets.UTF_8));
            BoundedBuffer out = new BoundedBuffer();
            BoundedBuffer err = new BoundedBuffer();
            channel.setInputStream(null);
            channel.setOutputStream(out);
            channel.setErrStream(err);
            channel.connect(CONNECT_TIMEOUT_MS);
            long deadline = System.nanoTime() + timeoutMs * 1_000_000L;
            while (!channel.isClosed()) {
                if (System.nanoTime() > deadline) {
                    throw new AdminException(AdminException.Kind.NETWORK, "Command timed out");
                }
                Thread.sleep(25);
            }
            return new Result(channel.getExitStatus(), out.text(), err.text());
        } catch (JSchException e) {
            dropSession();
            throw new AdminException(AdminException.Kind.NETWORK, e.getMessage(), null, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AdminException(AdminException.Kind.NETWORK, "Interrupted", null, e);
        } finally {
            if (channel != null) {
                channel.disconnect();
            }
        }
    }

    @Override
    public synchronized void close() {
        dropSession();
    }

    private void dropSession() {
        if (session != null) {
            session.disconnect();
            session = null;
        }
    }

    private void ensureConnected() throws AdminException {
        if (session != null && session.isConnected()) {
            return;
        }
        dropSession();
        if (settings.sshHost().isEmpty()) {
            throw new AdminException(AdminException.Kind.NOT_CONFIGURED, "SSH host is not set");
        }
        FingerprintRepository repository = new FingerprintRepository(settings.sshHostKey());
        try {
            JSch jsch = new JSch();
            boolean useKey = settings.sshAuth() == AdminSettings.SshAuth.KEY;
            if (useKey) {
                byte[] key = normalizeKey(settings.sshPrivateKey());
                byte[] pass = settings.sshPassphrase().isEmpty() ? null
                        : settings.sshPassphrase().getBytes(StandardCharsets.UTF_8);
                jsch.addIdentity("identity", key, null, pass);
            }
            Session s = jsch.getSession(settings.sshUser(), settings.sshHost(), settings.sshPort());
            s.setHostKeyRepository(repository);
            Properties config = new Properties();
            config.setProperty("StrictHostKeyChecking", "yes");
            config.setProperty("PreferredAuthentications",
                    useKey ? "publickey" : "password,keyboard-interactive");
            s.setConfig(config);
            if (!useKey) {
                s.setUserInfo(new PasswordInfo(settings.sshPassword()));
            }
            s.setServerAliveInterval(KEEPALIVE_MS);
            s.connect(CONNECT_TIMEOUT_MS);
            session = s;
        } catch (JSchException e) {
            throw translate(e, repository);
        }
    }

    @NonNull
    private AdminException translate(@NonNull JSchException e, @NonNull FingerprintRepository repository) {
        String fp = repository.captured();
        if (repository.lastResult == HostKeyRepository.NOT_INCLUDED) {
            return new AdminException(AdminException.Kind.HOST_KEY_UNKNOWN, "Unknown SSH host key", fp, e);
        }
        if (repository.lastResult == HostKeyRepository.CHANGED) {
            return new AdminException(AdminException.Kind.HOST_KEY_CHANGED, "SSH host key has changed", fp, e);
        }
        String msg = String.valueOf(e.getMessage());
        if (msg.contains("Auth fail") || msg.contains("Auth cancel") || msg.contains("USERAUTH")) {
            return new AdminException(AdminException.Kind.AUTH, "SSH authentication failed", null, e);
        }
        if (msg.contains("invalid privatekey") || msg.contains("passphrase")) {
            return new AdminException(AdminException.Kind.AUTH, "SSH private key is invalid or needs a passphrase",
                    null, e);
        }
        return new AdminException(AdminException.Kind.NETWORK, msg, null, e);
    }

    /** OpenSSH требует LF и завершающий перевод строки; вставка из буфера обмена часто приносит CRLF. */
    @NonNull
    static byte[] normalizeKey(@NonNull String raw) {
        String lf = raw.replace("\r\n", "\n").replace('\r', '\n').trim();
        return (lf + "\n").getBytes(StandardCharsets.UTF_8);
    }

    /** Отпечаток в формате OpenSSH: {@code SHA256:<base64 без паддинга>}. */
    @NonNull
    static String fingerprint(@NonNull byte[] key) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(key);
            return "SHA256:" + Base64Url.encode(hash).replace('-', '+').replace('_', '/');
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Закреплённый отпечаток вместо known_hosts: неизвестный или иной ключ отвергается до аутентификации. */
    private static final class FingerprintRepository implements HostKeyRepository {
        private final String pinned;
        @Nullable
        private String captured;
        int lastResult = OK;

        FingerprintRepository(@NonNull String pinned) {
            this.pinned = pinned;
        }

        @Nullable
        String captured() {
            return captured;
        }

        @Override
        public int check(String host, byte[] key) {
            captured = fingerprint(key);
            if (pinned.isEmpty()) {
                lastResult = NOT_INCLUDED;
            } else {
                lastResult = pinned.equals(captured) ? OK : CHANGED;
            }
            return lastResult;
        }

        @Override
        public void add(HostKey hostkey, UserInfo ui) {
        }

        @Override
        public void remove(String host, String type) {
        }

        @Override
        public void remove(String host, String type, byte[] key) {
        }

        @Override
        public String getKnownHostsRepositoryID() {
            return "freeturn-pinned";
        }

        @Override
        public HostKey[] getHostKey() {
            return new HostKey[0];
        }

        @Override
        public HostKey[] getHostKey(String host, String type) {
            return new HostKey[0];
        }
    }

    /** Отвечает на запросы пароля (password / keyboard-interactive), больше ни на что. */
    private static final class PasswordInfo implements UserInfo {
        private final String password;

        PasswordInfo(String password) {
            this.password = password;
        }

        @Override
        public String getPassphrase() {
            return null;
        }

        @Override
        public String getPassword() {
            return password;
        }

        @Override
        public boolean promptPassword(String message) {
            return true;
        }

        @Override
        public boolean promptPassphrase(String message) {
            return false;
        }

        @Override
        public boolean promptYesNo(String message) {
            return false;
        }

        @Override
        public void showMessage(String message) {
        }
    }

    /** Буфер вывода с потолком: вывод вышедшего из-под контроля процесса не должен съесть память. */
    private static final class BoundedBuffer extends ByteArrayOutputStream {
        @Override
        public synchronized void write(byte[] b, int off, int len) {
            if (size() + len <= MAX_OUTPUT_BYTES) {
                super.write(b, off, len);
            }
        }

        @Override
        public synchronized void write(int b) {
            if (size() < MAX_OUTPUT_BYTES) {
                super.write(b);
            }
        }

        @NonNull
        String text() {
            return new String(toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
