package dev.freeturn.client.admin;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.List;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

import dev.freeturn.client.model.AdminSettings;
import dev.freeturn.client.model.ClientPatch;
import dev.freeturn.client.model.ClientView;
import dev.freeturn.client.util.Hex;

/**
 * Администрирование через REST API сервера (Bearer-токен). Сертификат проверяется системными корнями;
 * самоподписанный можно закрепить по SHA-256 ({@link AdminSettings#apiCertPin()}).
 */
public final class RestAdminClient implements AdminClient {
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 20_000;
    private static final int MAX_BODY_BYTES = 8 * 1024 * 1024;

    private final String baseUrl;
    private final String token;
    private final PinningTrustManager trustManager;
    @Nullable
    private final SSLContext sslContext;

    public RestAdminClient(@NonNull AdminSettings settings) throws AdminException {
        String url = settings.apiUrl().trim();
        if (url.isEmpty()) {
            throw new AdminException(AdminException.Kind.NOT_CONFIGURED, "API address is not set");
        }
        this.baseUrl = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        this.token = settings.apiToken().trim();
        if (token.isEmpty()) {
            throw new AdminException(AdminException.Kind.NOT_CONFIGURED, "API token is not set");
        }
        this.trustManager = new PinningTrustManager(settings.apiCertPin());
        this.sslContext = baseUrl.regionMatches(true, 0, "https://", 0, 8) ? buildContext(trustManager) : null;
    }

    @NonNull
    @Override
    public List<ClientView> listClients() throws AdminException {
        return ClientViewParser.parseList(call("GET", "/v1/clients", null));
    }

    @NonNull
    @Override
    public ClientView getClient(@NonNull String id) throws AdminException {
        return ClientViewParser.parseOne(call("GET", clientPath(id), null));
    }

    @NonNull
    @Override
    public ClientView createClient(@Nullable String id, @NonNull ClientPatch patch) throws AdminException {
        try {
            JSONObject body = patch.toJson();
            if (id != null && !id.isEmpty()) {
                body.put("id", id);
            }
            return ClientViewParser.parseOne(call("POST", "/v1/clients", body.toString()));
        } catch (JSONException e) {
            throw new AdminException(AdminException.Kind.PROTOCOL, e.getMessage(), null, e);
        }
    }

    @NonNull
    @Override
    public ClientView updateClient(@NonNull String id, @NonNull ClientPatch patch) throws AdminException {
        if (patch.isEmpty()) {
            return getClient(id);
        }
        // POST - синоним PATCH на сервере: HttpURLConnection не умеет PATCH.
        return ClientViewParser.parseOne(call("POST", clientPath(id), patch.toJson().toString()));
    }

    @Override
    public void deleteClient(@NonNull String id) throws AdminException {
        call("DELETE", clientPath(id), null);
    }

    @NonNull
    @Override
    public ClientView resetUsage(@NonNull String id) throws AdminException {
        return ClientViewParser.parseOne(call("POST", clientPath(id) + "/reset-usage", ""));
    }

    @NonNull
    @Override
    public ClientView resetDevices(@NonNull String id) throws AdminException {
        return ClientViewParser.parseOne(call("POST", clientPath(id) + "/reset-devices", ""));
    }

    @Override
    public void close() {
        // Постоянных соединений нет.
    }

    @NonNull
    private static String clientPath(@NonNull String id) throws AdminException {
        try {
            return "/v1/clients/" + URLEncoder.encode(id, "UTF-8").replace("+", "%20");
        } catch (java.io.UnsupportedEncodingException e) {
            throw new AdminException(AdminException.Kind.PROTOCOL, e.getMessage(), null, e);
        }
    }

    @NonNull
    private String call(@NonNull String method, @NonNull String path, @Nullable String body) throws AdminException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(baseUrl + path).openConnection();
            if (conn instanceof HttpsURLConnection && sslContext != null) {
                HttpsURLConnection https = (HttpsURLConnection) conn;
                https.setSSLSocketFactory(sslContext.getSocketFactory());
                // Закреплённый сертификат важнее имени: самоподписанный часто выпускают на IP.
                https.setHostnameVerifier((host, session) -> trustManager.lastPinned()
                        || HttpsURLConnection.getDefaultHostnameVerifier().verify(host, session));
            }
            conn.setRequestMethod(method);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("Authorization", "Bearer " + token);
            conn.setRequestProperty("Accept", "application/json");
            if (body != null) {
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                conn.setDoOutput(true);
                conn.setFixedLengthStreamingMode(bytes.length);
                conn.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(bytes);
                }
            }
            int status = conn.getResponseCode();
            if (status >= 200 && status < 300) {
                return status == 204 ? "" : readAll(conn.getInputStream());
            }
            String errBody = readAll(conn.getErrorStream());
            throw mapStatus(status, errBody);
        } catch (SSLException e) {
            String fp = trustManager.lastFingerprint();
            if (fp != null && trustManager.lastRejected()) {
                throw new AdminException(AdminException.Kind.CERT_UNTRUSTED, "Untrusted TLS certificate", fp, e);
            }
            throw new AdminException(AdminException.Kind.NETWORK, e.getMessage(), null, e);
        } catch (SocketTimeoutException e) {
            throw new AdminException(AdminException.Kind.NETWORK, "Timeout", null, e);
        } catch (IOException e) {
            throw new AdminException(AdminException.Kind.NETWORK, e.getMessage(), null, e);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    @NonNull
    private static AdminException mapStatus(int status, @NonNull String body) {
        AdminException.Kind fallback;
        if (status == 401 || status == 403) {
            fallback = AdminException.Kind.AUTH;
        } else if (status == 404) {
            fallback = AdminException.Kind.NOT_FOUND;
        } else if (status == 409) {
            fallback = AdminException.Kind.CONFLICT;
        } else if (status == 400 || status == 413) {
            fallback = AdminException.Kind.INVALID;
        } else {
            fallback = AdminException.Kind.SERVER;
        }
        return ErrorBodies.toException(body, fallback);
    }

    @NonNull
    private static String readAll(@Nullable InputStream in) throws IOException {
        if (in == null) {
            return "";
        }
        try (InputStream is = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > MAX_BODY_BYTES) {
                    throw new IOException("Response is too large");
                }
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    @NonNull
    private static SSLContext buildContext(@NonNull PinningTrustManager tm) throws AdminException {
        try {
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{tm}, null);
            return ctx;
        } catch (GeneralSecurityException e) {
            throw new AdminException(AdminException.Kind.NETWORK, "TLS initialisation failed", null, e);
        }
    }

    /**
     * Доверяет системным корням, а при несовпадении - сертификату с закреплённым отпечатком.
     * Отпечаток отвергнутого сертификата запоминается, чтобы UI мог предложить его закрепить.
     */
    static final class PinningTrustManager implements X509TrustManager {
        private final X509TrustManager system;
        private final String pin;
        private volatile String lastFingerprint;
        private volatile boolean lastRejected;
        private volatile boolean lastPinned;

        PinningTrustManager(@NonNull String pin) throws AdminException {
            this.pin = pin.trim().replace(":", "").toLowerCase(java.util.Locale.ROOT);
            try {
                TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                tmf.init((KeyStore) null);
                X509TrustManager found = null;
                for (TrustManager tm : tmf.getTrustManagers()) {
                    if (tm instanceof X509TrustManager) {
                        found = (X509TrustManager) tm;
                        break;
                    }
                }
                if (found == null) {
                    throw new AdminException(AdminException.Kind.NETWORK, "No system trust manager");
                }
                this.system = found;
            } catch (GeneralSecurityException e) {
                throw new AdminException(AdminException.Kind.NETWORK, "TLS initialisation failed", null, e);
            }
        }

        @Nullable
        String lastFingerprint() {
            return lastFingerprint;
        }

        boolean lastRejected() {
            return lastRejected;
        }

        boolean lastPinned() {
            return lastPinned;
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            lastRejected = false;
            lastPinned = false;
            if (chain == null || chain.length == 0) {
                throw new CertificateException("empty certificate chain");
            }
            String fp = sha256(chain[0]);
            lastFingerprint = fp;
            if (!pin.isEmpty() && pin.equals(fp)) {
                lastPinned = true;
                return;
            }
            try {
                system.checkServerTrusted(chain, authType);
            } catch (CertificateException e) {
                lastRejected = true;
                throw e;
            }
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            throw new CertificateException("client certificates are not supported");
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return system.getAcceptedIssuers();
        }

        @NonNull
        private static String sha256(@NonNull X509Certificate cert) throws CertificateException {
            try {
                return Hex.encode(MessageDigest.getInstance("SHA-256").digest(cert.getEncoded()));
            } catch (GeneralSecurityException e) {
                throw new CertificateException(e);
            }
        }
    }
}
