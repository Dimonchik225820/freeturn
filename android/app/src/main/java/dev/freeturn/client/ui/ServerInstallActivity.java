package dev.freeturn.client.ui;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.ArrayAdapter;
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
import java.util.regex.Pattern;

import dev.freeturn.client.App;
import dev.freeturn.client.BuildConfig;
import dev.freeturn.client.R;
import dev.freeturn.client.admin.AdminException;
import dev.freeturn.client.admin.InstallOptions;
import dev.freeturn.client.admin.InstallerClient;
import dev.freeturn.client.databinding.ActivityServerInstallBinding;
import dev.freeturn.client.model.AdminSettings;
import dev.freeturn.client.model.ServerProfile;
import dev.freeturn.client.model.TunnelMode;

/**
 * Установка FreeTurn-сервера на VPS по SSH с помощью штатного установщика ядра. После успешной установки
 * создаёт профиль сервера (с владельческим клиентом и административным SSH-доступом) и открывает его редактор,
 * где остаётся добавить ссылки на VK-звонки.
 */
public final class ServerInstallActivity extends AppCompatActivity {
    private static final Pattern REPO = Pattern.compile("^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$");
    private static final int REST_PORT = 8443;
    private static final String[] OBF_PROFILES = {"rtpopus3", "rtpopus2", "rtpopus", "none"};

    private ActivityServerInstallBinding b;
    private App app;
    private boolean busy;
    /** Закреплённый отпечаток SSH-хоста; сбрасывается при смене адреса. */
    private String hostKey = "";
    private boolean installed;

    private final ActivityResultLauncher<String[]> keyPicker =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onKeyPicked);

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        app = App.of(this);
        b = ActivityServerInstallBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        InsetsUtil.applyBottom(b.scroll);
        b.toolbar.setNavigationOnClickListener(v -> finish());

        b.obfProfile.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, OBF_PROFILES));
        b.sshAuth.addOnButtonCheckedListener((g, checked, isChecked) -> {
            if (isChecked) {
                boolean key = checked == R.id.authKey;
                b.sshKeyGroup.setVisibility(key ? View.VISIBLE : View.GONE);
                b.sshPasswordLayout.setVisibility(key ? View.GONE : View.VISIBLE);
            }
        });
        b.backend.addOnButtonCheckedListener((g, checked, isChecked) -> {
            if (isChecked) {
                b.connectLayout.setVisibility(checked == R.id.backendExternal ? View.VISIBLE : View.GONE);
            }
        });
        b.sshKeyPick.setOnClickListener(v -> keyPicker.launch(new String[]{"*/*"}));
        b.probe.setOnClickListener(v -> probe());
        b.install.setOnClickListener(v -> confirmInstall());
        b.sshHost.addTextChangedListener(new SimpleWatcher(() -> hostKey = ""));
        b.sshPort.addTextChangedListener(new SimpleWatcher(() -> hostKey = ""));
        clearErrorsOnEdit();

        if (savedInstanceState == null) {
            b.sshAuth.check(R.id.authKey);
            b.backend.check(R.id.backendNew);
            b.sshPort.setText(String.valueOf(AdminSettings.DEFAULT_SSH_PORT));
            b.sshUser.setText("root");
            b.listenPort.setText(String.valueOf(InstallOptions.DEFAULT_LISTEN_PORT));
            b.obfProfile.setText(InstallOptions.DEFAULT_OBF_PROFILE, false);
            b.repo.setText(BuildConfig.RELEASE_REPO);
            b.version.setText("latest");
        }
    }

    private void clearErrorsOnEdit() {
        TextInputLayout[] layouts = {b.sshHostLayout, b.sshPortLayout, b.sshUserLayout, b.sshPasswordLayout,
                b.sshKeyLayout, b.publicHostLayout, b.listenPortLayout, b.connectLayout, b.repoLayout, b.versionLayout};
        for (TextInputLayout l : layouts) {
            if (l.getEditText() != null) {
                l.getEditText().addTextChangedListener(new SimpleWatcher(() -> l.setError(null)));
            }
        }
    }

    // ---- чтение формы -----------------------------------------------------------------------------------------

    @NonNull
    private static String text(@NonNull EditText e) {
        Editable t = e.getText();
        return t == null ? "" : t.toString().trim();
    }

    private static int number(@NonNull EditText e) {
        try {
            return Integer.parseInt(text(e));
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    private boolean require(@NonNull TextInputLayout layout, boolean ok, int message) {
        if (!ok) {
            layout.setError(getString(message));
        }
        return ok;
    }

    @Nullable
    private AdminSettings readSsh() {
        boolean ok = true;
        String host = text(b.sshHost);
        ok &= require(b.sshHostLayout, !host.isEmpty(), R.string.edit_err_ssh_host);
        int port = number(b.sshPort);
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
        if (!ok) {
            return null;
        }
        Editable phrase = b.sshPassphrase.getText();
        return AdminSettings.builder().transport(AdminSettings.Transport.SSH)
                .sshHost(host).sshPort(port).sshUser(user)
                .sshAuth(key ? AdminSettings.SshAuth.KEY : AdminSettings.SshAuth.PASSWORD)
                .sshPassword(key ? "" : password)
                .sshPrivateKey(key ? pem : "")
                .sshPassphrase(key && phrase != null ? phrase.toString() : "")
                .sshHostKey(hostKey)
                .managed(true)
                .build();
    }

    @Nullable
    private String readRepo() {
        String repo = text(b.repo);
        return require(b.repoLayout, REPO.matcher(repo).matches(), R.string.install_err_repo) ? repo : null;
    }

    /** Параметры установки или {@code null}, подсветив некорректные поля. */
    @Nullable
    private InstallOptions readOptions(@NonNull AdminSettings ssh) {
        boolean ok = true;
        String repo = readRepo();
        ok &= repo != null;
        String publicHost = text(b.publicHost);
        if (publicHost.isEmpty()) {
            publicHost = ssh.sshHost();
        }
        int listenPort = number(b.listenPort);
        ok &= require(b.listenPortLayout, listenPort > 0 && listenPort < 65536, R.string.install_err_port);
        boolean external = b.backend.getCheckedButtonId() == R.id.backendExternal;
        String connect = text(b.connect);
        if (external) {
            ok &= require(b.connectLayout, !connect.isEmpty(), R.string.install_err_connect);
        }
        if (!ok) {
            return null;
        }
        InstallOptions options = InstallOptions.builder()
                .backend(external ? InstallOptions.Backend.EXTERNAL : InstallOptions.Backend.NEW)
                .connect(external ? connect : "")
                .host(publicHost).listenPort(listenPort)
                .obfProfile(text(b.obfProfile))
                .version(text(b.version))
                .repo(repo)
                .build();
        try {
            options.validate();
        } catch (IllegalArgumentException e) {
            showMessage(R.string.install_err_options_title, e.getMessage());
            return null;
        }
        return options;
    }

    // ---- действия ---------------------------------------------------------------------------------------------

    private void setBusy(boolean on, @Nullable String message) {
        busy = on;
        b.progress.setVisibility(on ? View.VISIBLE : View.GONE);
        b.probe.setEnabled(!on);
        b.install.setEnabled(!on && !installed);
        if (message != null) {
            showStatus(message);
        }
    }

    private void showStatus(@NonNull String message) {
        b.status.setText(message);
        b.status.setVisibility(View.VISIBLE);
    }

    private void showMessage(int title, @Nullable String message) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setMessage(message == null ? "" : message)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void fail(@NonNull AdminException e, @NonNull Runnable retry) {
        b.progress.setVisibility(View.GONE);
        busy = false;
        b.probe.setEnabled(true);
        b.install.setEnabled(!installed);
        b.status.setVisibility(View.GONE);
        AdminErrorDialog.show(this, e, trusted -> {
            hostKey = trusted.detail() == null ? "" : trusted.detail();
            retry.run();
        });
    }

    private void probe() {
        if (busy) {
            return;
        }
        AdminSettings ssh = readSsh();
        String repo = readRepo();
        if (ssh == null || repo == null) {
            return;
        }
        setBusy(true, getString(R.string.install_probing));
        InstallerTask.run(this, app, ssh, repo, InstallerClient::probe, new AdminTask.Callback<InstallerClient.Probe>() {
            @Override
            public void onSuccess(InstallerClient.Probe p) {
                installed = p.installed;
                setBusy(false, describe(p, ssh));
            }

            @Override
            public void onError(@NonNull AdminException error) {
                fail(error, ServerInstallActivity.this::probe);
            }
        });
    }

    @NonNull
    private String describe(@NonNull InstallerClient.Probe p, @NonNull AdminSettings ssh) {
        String state = !p.installed ? getString(R.string.install_state_absent)
                : getString(p.running ? R.string.install_state_running : R.string.install_state_stopped, p.version);
        StringBuilder sb = new StringBuilder(state);
        sb.append('\n').append(getString(R.string.install_arch, p.arch));
        if (p.installed) {
            sb.append("\n\n").append(getString(R.string.install_already));
        }
        return sb.toString();
    }

    private void confirmInstall() {
        if (busy) {
            return;
        }
        AdminSettings ssh = readSsh();
        if (ssh == null) {
            return;
        }
        InstallOptions options = readOptions(ssh);
        if (options == null) {
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.install_confirm_title)
                .setMessage(getString(R.string.install_confirm_message, ssh.sshHost(), options.repo()))
                .setPositiveButton(R.string.install_action, (d, w) -> install(ssh, options))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void install(@NonNull AdminSettings ssh, @NonNull InstallOptions options) {
        setBusy(true, getString(R.string.install_running));
        InstallerTask.run(this, app, ssh, options.repo(), c -> c.install(options),
                new AdminTask.Callback<InstallerClient.InstallResult>() {
                    @Override
                    public void onSuccess(InstallerClient.InstallResult result) {
                        onInstalled(ssh, options, result);
                    }

                    @Override
                    public void onError(@NonNull AdminException error) {
                        fail(error, () -> install(readSshOrFallback(ssh), options));
                    }
                });
    }

    /** После доверия отпечатку повторяем установку с уже сохранённым ключом хоста. */
    @NonNull
    private AdminSettings readSshOrFallback(@NonNull AdminSettings previous) {
        return previous.toBuilder().sshHostKey(hostKey).build();
    }

    private void onInstalled(@NonNull AdminSettings ssh, @NonNull InstallOptions options,
                             @NonNull InstallerClient.InstallResult result) {
        if (!b.enableApi.isChecked()) {
            saveProfile(ssh, options, result, null);
            return;
        }
        setBusy(true, getString(R.string.install_enabling_api));
        InstallerTask.run(this, app, ssh.toBuilder().sshHostKey(hostKey).build(), options.repo(),
                c -> c.apiEnable("0.0.0.0:" + REST_PORT, true), new AdminTask.Callback<InstallerClient.ApiInfo>() {
                    @Override
                    public void onSuccess(InstallerClient.ApiInfo api) {
                        saveProfile(ssh, options, result, api);
                    }

                    @Override
                    public void onError(@NonNull AdminException error) {
                        // Сервер уже установлен: сохраняем профиль, а REST можно включить позже в «Управлении».
                        saveProfile(ssh, options, result, null);
                        Toast.makeText(ServerInstallActivity.this, R.string.install_api_failed, Toast.LENGTH_LONG).show();
                    }
                });
    }

    private void saveProfile(@NonNull AdminSettings ssh, @NonNull InstallOptions options,
                             @NonNull InstallerClient.InstallResult result,
                             @Nullable InstallerClient.ApiInfo api) {
        String host = options.host();
        String peerHost = host.indexOf(':') >= 0 && !host.startsWith("[") ? "[" + host + "]" : host;
        String obfProfile = text(b.obfProfile);
        ServerProfile.Builder profile = ServerProfile.builder()
                .name(host)
                .peer(peerHost + ":" + options.listenPort())
                .clientId(result.owner.client.clientId)
                .tunnelMode(TunnelMode.WG)
                .wgConfig(result.owner.wgConfig)
                .obfProfile(obfProfile)
                .obfKey(result.obfKey)
                .vkLinks(java.util.Collections.emptyList())
                .admin(ssh.toBuilder().sshHostKey(hostKey).build());
        ServerProfile saved = profile.build();
        app.io().execute(() -> {
            try {
                boolean first = app.servers().getAll().isEmpty();
                app.servers().save(saved);
                if (first) {
                    app.settings().setSelectedServerId(saved.id());
                }
                runOnUiThread(() -> showDone(saved, result, api, options.host()));
            } catch (IOException e) {
                runOnUiThread(() -> {
                    setBusy(false, null);
                    Toast.makeText(this, R.string.error_save_failed, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void showDone(@NonNull ServerProfile saved, @NonNull InstallerClient.InstallResult result,
                          @Nullable InstallerClient.ApiInfo api, @NonNull String host) {
        setBusy(false, getString(R.string.install_done_status));
        installed = true;
        b.install.setEnabled(false);
        String message = getString(R.string.install_done_message)
                + (result.needsRestart ? "\n\n" + getString(R.string.install_done_restart) : "");
        Runnable showFinal = () -> showFinalDialog(saved, message);
        if (api != null && api.enabled) {
            RestApiDialog.show(this, host, api, showFinal);
        } else {
            showFinal.run();
        }
    }

    private void showFinalDialog(@NonNull ServerProfile saved, @NonNull String message) {
        MaterialAlertDialogBuilder done = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.install_done_title)
                .setMessage(message)
                .setCancelable(false)
                .setPositiveButton(R.string.install_done_edit, (d, w) -> {
                    startActivity(new Intent(this, ServerEditActivity.class)
                            .putExtra(ServerEditActivity.EXTRA_SERVER_ID, saved.id()));
                    finish();
                });
        done.show();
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

    /** {@link TextWatcher}, реагирующий только на факт изменения текста. */
    private static final class SimpleWatcher implements TextWatcher {
        private final Runnable onChange;

        SimpleWatcher(@NonNull Runnable onChange) {
            this.onChange = onChange;
        }

        @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }

        @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }

        @Override public void afterTextChanged(Editable s) {
            onChange.run();
        }
    }
}
