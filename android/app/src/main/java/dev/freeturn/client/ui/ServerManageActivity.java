package dev.freeturn.client.ui;

import android.os.Bundle;
import android.view.View;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;

import java.util.List;

import dev.freeturn.client.App;
import dev.freeturn.client.BuildConfig;
import dev.freeturn.client.R;
import dev.freeturn.client.admin.AdminException;
import dev.freeturn.client.admin.InstallerClient;
import dev.freeturn.client.databinding.ActivityServerManageBinding;
import dev.freeturn.client.model.AdminSettings;
import dev.freeturn.client.model.ServerProfile;

/** Управление установленным сервером по SSH: статус, перезапуск, остановка, обновление, логи, удаление. */
public final class ServerManageActivity extends AppCompatActivity {
    public static final String EXTRA_SERVER_ID = "server_id";

    private static final int LOG_TAIL = 200;

    private ActivityServerManageBinding b;
    private App app;
    private String serverId;
    private boolean busy;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        app = App.of(this);
        serverId = getIntent().getStringExtra(EXTRA_SERVER_ID);
        ServerProfile server = serverId == null ? null : app.servers().get(serverId);
        if (server == null || !isSsh(server)) {
            finish();
            return;
        }
        b = ActivityServerManageBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        InsetsUtil.applyBottom(b.scroll);
        b.toolbar.setSubtitle(server.displayName());
        b.toolbar.setNavigationOnClickListener(v -> finish());
        b.toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_refresh) {
                refresh();
                return true;
            }
            return false;
        });
        b.restart.setOnClickListener(v -> run(R.string.manage_restarting, c -> {
            c.restart();
            return null;
        }, R.string.manage_restarted));
        b.stop.setOnClickListener(v -> confirm(R.string.manage_stop_title, R.string.manage_stop_message,
                R.string.manage_stop,
                () -> run(R.string.manage_stopping, c -> {
                    c.stop();
                    return null;
                }, R.string.manage_stopped)));
        b.update.setOnClickListener(v -> run(R.string.manage_updating, c -> {
            c.update();
            return null;
        }, R.string.manage_updated));
        b.showLogs.setOnClickListener(v -> loadLogs());
        b.uninstall.setOnClickListener(v -> chooseUninstall());
        refresh();
    }

    private static boolean isSsh(@NonNull ServerProfile p) {
        return p.admin() != null && p.admin().transport() == AdminSettings.Transport.SSH;
    }

    /** Актуальные настройки SSH: доверие к отпечатку может обновить профиль между вызовами. */
    @Nullable
    private AdminSettings ssh() {
        ServerProfile p = app.servers().get(serverId);
        return p != null && isSsh(p) ? p.admin() : null;
    }

    private void setBusy(boolean on) {
        busy = on;
        b.progress.setVisibility(on ? View.VISIBLE : View.INVISIBLE);
        for (View v : new View[]{b.restart, b.stop, b.update, b.showLogs, b.uninstall}) {
            v.setEnabled(!on);
        }
    }

    private void confirm(int title, int message, int action, @NonNull Runnable onConfirm) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(action, (d, w) -> onConfirm.run())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private <T> void call(@NonNull InstallerTask.Call<T> call, @NonNull AdminTask.Callback<T> callback) {
        AdminSettings ssh = ssh();
        if (ssh == null) {
            finish();
            return;
        }
        setBusy(true);
        InstallerTask.run(this, app, ssh, BuildConfig.RELEASE_REPO, call, new AdminTask.Callback<T>() {
            @Override
            public void onSuccess(T value) {
                setBusy(false);
                callback.onSuccess(value);
            }

            @Override
            public void onError(@NonNull AdminException error) {
                setBusy(false);
                callback.onError(error);
            }
        });
    }

    private void refresh() {
        if (busy) {
            return;
        }
        b.stateTitle.setText(R.string.manage_checking);
        b.stateDetail.setText("");
        call(InstallerClient::probe, new AdminTask.Callback<InstallerClient.Probe>() {
            @Override
            public void onSuccess(InstallerClient.Probe p) {
                if (!p.installed) {
                    b.stateTitle.setText(R.string.install_state_absent);
                    b.stateDetail.setText(R.string.manage_not_installed_hint);
                    return;
                }
                b.stateTitle.setText(getString(p.running ? R.string.install_state_running
                        : R.string.install_state_stopped, p.version));
                b.stateDetail.setText(getString(R.string.install_arch, p.arch));
            }

            @Override
            public void onError(@NonNull AdminException error) {
                b.stateTitle.setText(R.string.manage_unreachable);
                AdminTask.showError(ServerManageActivity.this, app, serverId, error, ServerManageActivity.this::refresh);
            }
        });
    }

    private void run(int progressText, @NonNull InstallerTask.Call<Void> action, int doneText) {
        b.stateTitle.setText(progressText);
        b.stateDetail.setText("");
        call(action, new AdminTask.Callback<Void>() {
            @Override
            public void onSuccess(Void value) {
                Snackbar.make(b.getRoot(), doneText, Snackbar.LENGTH_SHORT).show();
                refresh();
            }

            @Override
            public void onError(@NonNull AdminException error) {
                refresh();
                AdminTask.showError(ServerManageActivity.this, app, serverId, error,
                        () -> run(progressText, action, doneText));
            }
        });
    }

    private void loadLogs() {
        call(c -> c.logs(LOG_TAIL), new AdminTask.Callback<List<String>>() {
            @Override
            public void onSuccess(List<String> lines) {
                b.log.setText(lines.isEmpty() ? getString(R.string.manage_logs_empty) : String.join("\n", lines));
                b.log.setVisibility(View.VISIBLE);
            }

            @Override
            public void onError(@NonNull AdminException error) {
                AdminTask.showError(ServerManageActivity.this, app, serverId, error, ServerManageActivity.this::loadLogs);
            }
        });
    }

    private void chooseUninstall() {
        InstallerClient.Target[] targets = {InstallerClient.Target.FREETURN, InstallerClient.Target.WIREGUARD,
                InstallerClient.Target.ALL};
        String[] labels = {getString(R.string.manage_uninstall_freeturn), getString(R.string.manage_uninstall_wg),
                getString(R.string.manage_uninstall_all)};
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.manage_uninstall_title)
                .setItems(labels, (d, which) -> confirm(R.string.manage_uninstall_confirm_title,
                        R.string.manage_uninstall_confirm_message, R.string.manage_uninstall,
                        () -> run(R.string.manage_uninstalling, c -> {
                            c.uninstall(targets[which]);
                            return null;
                        }, R.string.manage_uninstalled)))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
