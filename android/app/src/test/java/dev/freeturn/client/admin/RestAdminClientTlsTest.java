package dev.freeturn.client.admin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;

import java.io.File;
import java.io.FileInputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import dev.freeturn.client.model.AdminSettings;
import dev.freeturn.client.util.Hex;

/** Проверка TLS: самоподписанный сертификат отвергается, пока его отпечаток не закреплён. */
public class RestAdminClientTlsTest {
    private static final String TOKEN = "t".repeat(40);
    private static HttpsServer server;
    private static String fingerprint;
    private static File dir;

    @BeforeClass
    public static void start() throws Exception {
        dir = Files.createTempDirectory("tls").toFile();
        File ks = new File(dir, "ks.p12");
        Process p = new ProcessBuilder("keytool", "-genkeypair", "-alias", "srv", "-keyalg", "RSA", "-keysize", "2048",
                "-validity", "2", "-dname", "CN=freeturn-test", "-keystore", ks.getPath(), "-storetype", "PKCS12",
                "-storepass", "changeit", "-keypass", "changeit").redirectErrorStream(true).start();
        p.getInputStream().readAllBytes();
        assertTrue(p.waitFor(60, TimeUnit.SECONDS) && p.exitValue() == 0);

        KeyStore store = KeyStore.getInstance("PKCS12");
        try (FileInputStream in = new FileInputStream(ks)) {
            store.load(in, "changeit".toCharArray());
        }
        Certificate cert = store.getCertificate("srv");
        fingerprint = Hex.encode(MessageDigest.getInstance("SHA-256").digest(cert.getEncoded()));

        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(store, "changeit".toCharArray());
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), null, null);
        server = HttpsServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(ctx));
        server.createContext("/", ex -> {
            byte[] body = "{\"clients\":[]}".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
    }

    @AfterClass
    public static void stop() {
        server.stop(0);
    }

    private static RestAdminClient client(String pin) throws AdminException {
        // Адрес 127.0.0.1 не входит в CN сертификата: закреплённый сертификат важнее имени.
        String url = "https://127.0.0.1:" + server.getAddress().getPort();
        return new RestAdminClient(AdminSettings.builder().apiUrl(url).apiToken(TOKEN).apiCertPin(pin).build());
    }

    @Test
    public void untrustedCertificateReportsItsFingerprint() throws Exception {
        try {
            client("").listClients();
            fail("self-signed certificate was accepted");
        } catch (AdminException e) {
            assertEquals(AdminException.Kind.CERT_UNTRUSTED, e.kind());
            assertEquals(fingerprint, e.detail());
        }
    }

    @Test
    public void pinnedCertificateIsAccepted() throws Exception {
        assertTrue(client(fingerprint).listClients().isEmpty());
        // Формат с двоеточиями и в верхнем регистре, как его показывают браузеры.
        StringBuilder colon = new StringBuilder();
        for (int i = 0; i < fingerprint.length(); i += 2) {
            colon.append(i == 0 ? "" : ":").append(fingerprint, i, i + 2);
        }
        assertTrue(client(colon.toString().toUpperCase()).listClients().isEmpty());
    }

    @Test
    public void wrongPinIsRejected() throws Exception {
        String wrong = "00".repeat(32);
        try {
            client(wrong).listClients();
            fail("wrong pin accepted");
        } catch (AdminException e) {
            assertEquals(AdminException.Kind.CERT_UNTRUSTED, e.kind());
            assertNotNull(e.detail());
            assertEquals(fingerprint, e.detail());
        }
    }
}
