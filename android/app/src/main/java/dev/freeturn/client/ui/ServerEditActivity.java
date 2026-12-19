package dev.freeturn.client.ui;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputLayout;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import dev.freeturn.client.App;
import dev.freeturn.client.R;
import dev.freeturn.client.admin.AdminClient;
import dev.freeturn.client.admin.AdminClientFactory;
import dev.freeturn.client.admin.AdminException;
import dev.freeturn.client.databinding.ActivityServerEditBinding;
import dev.freeturn.client.model.AdminSettings;
import dev.freeturn.client.model.ServerProfile;
import dev.freeturn.client.model.TunnelMode;
import dev.freeturn.client.util.Hex;

/** Создание и редактирование профиля сервера, включая необязательные параметры администрирования. */
public final class ServerEditActivity extends AppCompatActivity {
    public static final String EXTRA_SERVER_ID = "server_id";

    private static final int MAX_KEY_BYTES = 64 * 1024;

    private ActivityServerEditBinding b;
    private App app;
    private String serverId;
    private boolean existing;

    private final ActivityResultLauncher<String[]> keyPicker =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onKeyPicked);

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        app = App.of(this);
        b = ActivityServerEditBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        InsetsUtil.applyBottom(b.scroll);

        String id = getIntent().getStringExtra(EXTRA_SERVER_ID);
        ServerProfile profile = id == null ? null : app.servers().get(id);
        existing = profile != null;
        serverId = existing ? profile.id() : null;
        b.toolbar.setTitle(existing ? R.string.edit_title : R.string.edit_title_new);
        b.toolbar.setNavigationOnClickListener(v -> finish());
        b.toolbar.setOnMenuItemClickListener(item -> {
            int itemId = item.getItemId();
            if (itemId == R.id.action_save) {
                save();
            } else if (itemId == R.id.action_admin) {
                openAdmin();
            } else if (itemId == R.id.action_test_admin) {
                testAdmin();
            } else {
                return false;
            }
            return true;
        });
        b.toolbar.getMenu().findItem(R.id.action_admin).setVisible(existing);

        b.clientIdLayout.setEndIconOnClickListener(v -> b.clientId.setText(Hex.randomClientId()));
        b.adminSwitch.setOnCheckedChangeListener((v, on) -> b.adminGroup.setVisibility(on ? View.VISIBLE : View.GONE));
        b.adminTransport.addOnButtonCheckedListener((g, checked, isChecked) -> {
            if (isChecked) {
                boolean ssh = checked == R.id.transportSsh;
                b.sshGroup.setVisibility(ssh ? View.VISIBLE : View.GONE);
                b.restGroup.setVisibility(ssh ? View.GONE : View.VISIBLE);
            }
        });
        b.sshAuth.addOnButtonCheckedListener((g, checked, isChecked) -> {
            if (isChecked) {
                boolean key = checked == R.id.authKey;
                b.sshKeyGroup.setVisibility(key ? View.VISIBLE : View.GONE);
                b.sshPasswordLayout.setVisibility(key ? View.GONE : View.VISIBLE);
            }
        });
        b.sshKeyPick.setOnClickListener(v -> keyPicker.launch(new String[]{"*/*"}));
        clearErrorsOnEdit();

        if (savedInstanceState == null) {
            populate(profile);
        }
    }

    private void populate(@Nullable ServerProfile p) {
        if (p == null) {
            b.clientId.setText(Hex.randomClientId());
            b.mtu.setText(String.valueOf(ServerProfile.DEFAULT_MTU));
            b.streams.setText(String.valueOf(ServerProfile.DEFAULT_STREAMS));
            b.tunnelMode.check(R.id.modeWg);
            b.adminTransport.check(R.id.transportSsh);
            b.sshAuth.check(R.id.authKey);
            b.sshPort.setText(String.valueOf(AdminSettings.DEFAULT_SSH_PORT));
            b.sshUser.setText("root");
            b.binary.setText(AdminSettings.DEFAULT_BINARY);
            b.clientsFile.setText(AdminSettings.DEFAULT_CLIENTS_FILE);
            return;
        }
        b.name.setText(p.name());
        b.peer.setText(p.peer());
        b.clientId.setText(p.clientId());
        b.links.setText(android.text.TextUtils.join("\n", p.vkLinks()));
        b.tunnelMode.check(p.tunnelMode() == TunnelMode.AWG ? R.id.modeAwg : R.id.modeWg);
        b.wgConfig.setText(p.wgConfig());
        b.mtu.setText(String.valueOf(p.mtu()));
        b.streams.setText(String.valueOf(p.streams()));
        b.obfProfile.setText(p.obfProfile());
        b.obfKey.setText(p.obfKey());

        AdminSettings a = p.admin();
        AdminSettings d = a == null ? AdminSettings.builder().build() : a;
        b.adminSwitch.setChecked(a != null);
        b.adminTransport.check(d.transport() == AdminSettings.Transport.REST ? R.id.transportRest : R.id.transportSsh);
        b.sshHost.setText(d.sshHost());
        b.sshPort.setText(String.valueOf(d.sshPort()));
        b.sshUser.setText(d.sshUser());
        b.sshAuth.check(d.sshAuth() == AdminSettings.SshAuth.PASSWORD ? R.id.authPassword : R.id.authKey);
        b.sshPassword.setText(d.sshPassword());
        b.sshKey.setText(d.sshPrivateKey());
        b.sshPassphrase.setText(d.sshPassphrase());
        b.binary.setText(d.remoteBinary());
        b.clientsFile.setText(d.clientsFile());
        b.hostKey.setText(d.sshHostKey());
        b.apiUrl.setText(d.apiUrl());
        b.apiToken.setText(d.apiToken());
        b.apiPin.setText(d.apiCertPin());
    }

    private void clearErrorsOnEdit() {
        TextInputLayout[] layouts = {b.nameLayout, b.peerLayout, b.clientIdLayout, b.linksLayout, b.wgLayout,
                b.mtuLayout, b.streamsLayout, b.obfKeyLayout, b.sshHostLayout, b.sshPortLayout, b.sshUserLayout,
                b.sshPasswordLayout, b.sshKeyLayout, b.apiUrlLayout, b.apiTokenLayout};
        for (TextInputLayout l : layouts) {
            if (l.getEditText() != null) {
                l.getEditText().addTextChangedListener(new TextWatcher() {
                    @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) { }
                    @Override public void onTextChanged(CharSequence s, int st, int bf, int c) { }
                    @Override public void afterTextChanged(Editable s) { l.setError(null); }
                });
            }
        }
    }

    // ---- чтение формы -----------------------------------------------------------------------------------------

    @NonNull
    private static String text(@NonNull android.widget.EditText e) {
        Editable t = e.getText();
        return t == null ? "" : t.toString().trim();
    }

    private static int number(@NonNull android.widget.EditText e, int fallback) {
        try {
            return Integer.parseInt(text(e));
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private boolean require(@NonNull TextInputLayout layout, boolean ok, int message) {
        if (!ok) {
            layout.setError(getString(message));
        }
        return ok;
    }

    private static boolean validPeer(@NonNull String peer) {
        int colon = peer.lastIndexOf(':');
        if (colon <= 0 || colon == peer.length() - 1 || peer.indexOf(' ') >= 0) {
            return false;
        }
        try {
            int port = Integer.parseInt(peer.substring(colon + 1));
            return port > 0 && port < 65536;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    @NonNull
    private static List<String> splitLinks(@NonNull String raw) {
        List<String> out = new ArrayList<>();
        for (String part : raw.split("[\\s,]+")) {
            if (!part.isEmpty()) {
                out.add(part);
            }
        }
        return out;
    }

    /** Читает форму в профиль или возвращает {@code null}, подсветив некорректные поля. */
    @Nullable
    private ServerProfile readForm(boolean requireAdmin) {
        boolean ok = true;
        String peer = text(b.peer);
        ok &= require(b.peerLayout, validPeer(peer), R.string.edit_err_peer);
        String clientId = text(b.clientId).toLowerCase(java.util.Locale.ROOT);
        ok &= require(b.clientIdLayout, Hex.isClientId(clientId), R.string.edit_err_client_id);
        List<String> links = splitLinks(text(b.links));
        ok &= require(b.linksLayout, !links.isEmpty(), R.string.edit_err_links);
        String wg = text(b.wgConfig);
        ok &= require(b.wgLayout, !wg.isEmpty(), R.string.edit_err_wg);
        int mtu = number(b.mtu, -1);
        ok &= require(b.mtuLayout, mtu >= 576 && mtu <= 9000, R.string.edit_err_mtu);
        int streams = number(b.streams, -1);
        ok &= require(b.streamsLayout, streams >= 1 && streams <= ServerProfile.MAX_STREAMS, R.string.edit_err_streams);
        String obfKey = text(b.obfKey);
        ok &= require(b.obfKeyLayout, obfKey.isEmpty() || Hex.isObfKey(obfKey), R.string.edit_err_obf_key);

        AdminSettings admin = null;
        if (b.adminSwitch.isChecked()) {
            admin = readAdmin();
            if (admin == null) {
                ok = false;
            }
        } else if (requireAdmin) {
            Toast.makeText(this, R.string.admin_err_not_configured, Toast.LENGTH_SHORT).show();
            return null;
        }
        if (!ok) {
            return null;
        }
        ServerProfile.Builder builder = serverId == null ? ServerProfile.builder() : ServerProfile.builder(serverId);
        return builder.name(text(b.name)).peer(peer).clientId(clientId).vkLinks(links)
                .tunnelMode(b.tunnelMode.getCheckedButtonId() == R.id.modeAwg ? TunnelMode.AWG : TunnelMode.WG)
                .wgConfig(wg).mtu(mtu).streams(streams)
                .obfProfile(text(b.obfProfile)).obfKey(obfKey)
                .admin(admin).build();
    }

    @Nullable
    private AdminSettings readAdmin() {
        AdminSettings.Builder a = AdminSettings.builder();
        boolean rest = b.adminTransport.getCheckedButtonId() == R.id.transportRest;
        boolean ok = true;
        if (rest) {
            String url = text(b.apiUrl);
            ok &= require(b.apiUrlLayout, url.startsWith("https://") || url.startsWith("http://"), R.string.edit_err_api_url);
            String token = text(b.apiToken);
            ok &= require(b.apiTokenLayout, token.length() >= 32, R.string.edit_err_api_token);
            a.transport(AdminSettings.Transport.REST).apiUrl(url).apiToken(token).apiCertPin(text(b.apiPin));
        } else {
            String host = text(b.sshHost);
            ok &= require(b.sshHostLayout, !host.isEmpty(), R.string.edit_err_ssh_host);
            int port = number(b.sshPort, -1);
            ok &= require(b.sshPortLayout, port > 0 && port < 65536, R.string.edit_err_ssh_port);
            String user = text(b.sshUser);
            ok &= require(b.sshUserLayout, !user.isEmpty(), R.string.edit_err_ssh_user);
            boolean key = b.sshAuth.getCheckedButtonId() == R.id.authKey;
            Editable keyText = b.sshKey.getText();
            String pem = keyText == null ? "" : keyText.toString().trim();
            Editable pass = b.sshPassword.getText();
            String password = pass == null ? "" : pass.toString();
            if (key) {
                ok &= require(b.sshKeyLayout, pem.contains("PRIVATE KEY"), R.string.edit_err_ssh_key);
            } else {
                ok &= require(b.sshPasswordLayout, !password.isEmpty(), R.string.edit_err_ssh_password);
            }
            Editable phrase = b.sshPassphrase.getText();
            a.transport(AdminSettings.Transport.SSH).sshHost(host).sshPort(port).sshUser(user)
                    .sshAuth(key ? AdminSettings.SshAuth.KEY : AdminSettings.SshAuth.PASSWORD)
                    .sshPassword(key ? "" : password)
                    .sshPrivateKey(key ? pem : "")
                    .sshPassphrase(key && phrase != null ? phrase.toString() : "")
                    .sshHostKey(text(b.hostKey))
                    .remoteBinary(orDefault(text(b.binary), AdminSettings.DEFAULT_BINARY))
                    .clientsFile(orDefault(text(b.clientsFile), AdminSettings.DEFAULT_CLIENTS_FILE));
        }
        return ok ? a.build() : null;
    }

    @NonNull
    private static String orDefault(@NonNull String v, @NonNull String def) {
        return v.isEmpty() ? def : v;
    }

    // ---- действия ---------------------------------------------------------------------------------------------

    private void save() {
        ServerProfile p = readForm(false);
        if (p == null) {
            return;
        }
        app.io().execute(() -> {
            String error = validateCore(p);
            if (error != null) {
                runOnUiThread(() -> b.wgLayout.setError(error));
                return;
            }
            try {
                boolean first = app.servers().getAll().isEmpty();
                app.servers().save(p);
                if (first) {
                    app.settings().setSelectedServerId(p.id());
                }
                runOnUiThread(this::finish);
            } catch (IOException e) {
                runOnUiThread(() -> Toast.makeText(this, R.string.error_save_failed, Toast.LENGTH_LONG).show());
            }
        });
    }

    /** Проверка конфигурации ядром: WireGuard-конфиг и итоговый JSON. */
    @Nullable
    private String validateCore(@NonNull ServerProfile p) {
        try {
            app.core().parseTunnel(p.wgConfig(), p.mtu());
        } catch (Exception e) {
            return e.getMessage() == null ? getString(R.string.edit_err_wg) : e.getMessage();
        }
        String config = dev.freeturn.client.core.CoreConfigFactory.build(p, "validate", app.core().defaultConfigJson());
        String err = app.core().validate(config);
        return err.isEmpty() ? null : err;
    }

    private void openAdmin() {
        ServerProfile p = app.servers().get(serverId);
        if (p == null || !p.hasAdmin()) {
            Toast.makeText(this, R.string.edit_admin_save_first, Toast.LENGTH_SHORT).show();
            return;
        }
        startActivity(new Intent(this, AdminClientsActivity.class)
                .putExtra(AdminClientsActivity.EXTRA_SERVER_ID, p.id()));
    }

    private void testAdmin() {
        if (!b.adminSwitch.isChecked()) {
            Toast.makeText(this, R.string.admin_err_not_configured, Toast.LENGTH_SHORT).show();
            return;
        }
        AdminSettings admin = readAdmin();
        if (admin == null) {
            return;
        }
        ServerProfile probe = ServerProfile.builder("probe").peer("probe:1").admin(admin).build();
        Toast.makeText(this, R.string.admin_testing, Toast.LENGTH_SHORT).show();
        app.io().execute(() -> {
            try (AdminClient client = AdminClientFactory.create(probe)) {
                int count = client.listClients().size();
                runOnUiThread(() -> new MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.admin_test_ok_title)
                        .setMessage(getString(R.string.admin_test_ok_message, count))
                        .setPositiveButton(android.R.string.ok, null)
                        .show());
            } catch (AdminException e) {
                runOnUiThread(() -> AdminErrorDialog.show(this, e, this::applyTrust));
            }
        });
    }

    private void applyTrust(@NonNull AdminException e) {
        switch (e.kind()) {
            case HOST_KEY_UNKNOWN:
            case HOST_KEY_CHANGED:
                b.hostKey.setText(e.detail());
                break;
            case CERT_UNTRUSTED:
                b.apiPin.setText(e.detail());
                break;
            default:
                return;
        }
        testAdmin();
    }

    private void onKeyPicked(@Nullable Uri uri) {
        if (uri == null) {
            return;
        }
        app.io().execute(() -> {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) {
                    throw new IOException("no stream");
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > MAX_KEY_BYTES) {
                        throw new IOException("too large");
                    }
                }
                String pem = new String(out.toByteArray(), StandardCharsets.UTF_8);
                runOnUiThread(() -> b.sshKey.setText(pem));
            } catch (IOException e) {
                runOnUiThread(() -> Toast.makeText(this, R.string.edit_err_ssh_key_file, Toast.LENGTH_LONG).show());
            }
        });
    }
}
