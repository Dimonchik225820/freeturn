package dev.freeturn.client.ui;

import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputLayout;

import java.io.IOException;

import dev.freeturn.client.App;
import dev.freeturn.client.R;
import dev.freeturn.client.admin.AdminClient;
import dev.freeturn.client.admin.AdminClientFactory;
import dev.freeturn.client.admin.AdminException;
import dev.freeturn.client.databinding.ActivityServerAdminBinding;
import dev.freeturn.client.model.AdminSettings;
import dev.freeturn.client.model.ServerProfile;

/**
 * Параметры административного доступа к серверу (SSH или REST API): ввод, проверка подключения, доверие к
 * отпечатку хоста. Сохраняется в профиль уже существующего сервера.
 */
public final class ServerAdminActivity extends AppCompatActivity {
    public static final String EXTRA_SERVER_ID = "server_id";

    private ActivityServerAdminBinding b;
    private App app;
    private String serverId;
    private boolean managed;

    private final ActivityResultLauncher<String[]> keyPicker =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onKeyPicked);

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        app = App.of(this);
        ServerProfile profile = app.servers().get(String.valueOf(getIntent().getStringExtra(EXTRA_SERVER_ID)));
        if (profile == null) {
            finish();
            return;
        }
        serverId = profile.id();
        b = ActivityServerAdminBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        InsetsUtil.applyBottom(b.scroll);

        b.toolbar.setSubtitle(profile.displayName());
        b.toolbar.setNavigationOnClickListener(v -> finish());
        b.toolbar.getMenu().findItem(R.id.action_remove_admin).setVisible(profile.hasAdmin());
        b.toolbar.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.action_save) {
                save();
            } else if (id == R.id.action_test_admin) {
                testAdmin();
            } else if (id == R.id.action_remove_admin) {
                confirmRemove();
            } else {
                return false;
            }
            return true;
        });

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

    private void populate(@NonNull ServerProfile p) {
        AdminSettings stored = p.admin();
        managed = stored != null && stored.managed();
        AdminSettings d = stored;
        if (d == null) {
            String host = p.peer().contains(":") ? p.peer().substring(0, p.peer().lastIndexOf(':')) : p.peer();
            d = AdminSettings.builder().sshHost(host).sshUser("root").build();
        }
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
        TextInputLayout[] layouts = {b.sshHostLayout, b.sshPortLayout, b.sshUserLayout, b.sshPasswordLayout,
                b.sshKeyLayout, b.apiUrlLayout, b.apiTokenLayout};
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
    private static String text(@NonNull EditText e) {
        Editable t = e.getText();
        return t == null ? "" : t.toString().trim();
    }

    private static int number(@NonNull EditText e, int fallback) {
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

    @NonNull
    private static String orDefault(@NonNull String v, @NonNull String def) {
        return v.isEmpty() ? def : v;
    }

    /** Читает форму или возвращает {@code null}, подсветив некорректные поля. */
    @Nullable
    private AdminSettings readAdmin() {
        AdminSettings.Builder a = AdminSettings.builder().managed(managed);
        boolean ok = true;
        if (b.adminTransport.getCheckedButtonId() == R.id.transportRest) {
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

    // ---- действия ---------------------------------------------------------------------------------------------

    private void save() {
        AdminSettings admin = readAdmin();
        if (admin == null) {
            return;
        }
        app.io().execute(() -> {
            ServerProfile current = app.servers().get(serverId);
            if (current == null) {
                runOnUiThread(this::finish);
                return;
            }
            try {
                app.servers().save(current.toBuilder().admin(admin).build());
                runOnUiThread(this::finish);
            } catch (IOException e) {
                runOnUiThread(() -> Toast.makeText(this, R.string.error_save_failed, Toast.LENGTH_LONG).show());
            }
        });
    }

    private void confirmRemove() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.admin_remove_title)
                .setMessage(R.string.admin_remove_message)
                .setPositiveButton(R.string.action_delete, (d, w) -> app.io().execute(() -> {
                    ServerProfile current = app.servers().get(serverId);
                    try {
                        if (current != null) {
                            app.servers().save(current.toBuilder().admin(null).build());
                        }
                        runOnUiThread(this::finish);
                    } catch (IOException e) {
                        runOnUiThread(() -> Toast.makeText(this, R.string.error_save_failed, Toast.LENGTH_LONG).show());
                    }
                }))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void testAdmin() {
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
            try {
                String pem = KeyFileReader.read(this, uri);
                runOnUiThread(() -> b.sshKey.setText(pem));
            } catch (IOException e) {
                runOnUiThread(() -> Toast.makeText(this, R.string.edit_err_ssh_key_file, Toast.LENGTH_LONG).show());
            }
        });
    }
}
