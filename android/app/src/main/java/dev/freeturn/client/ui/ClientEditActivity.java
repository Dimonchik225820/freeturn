package dev.freeturn.client.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.datepicker.CalendarConstraints;
import com.google.android.material.datepicker.DateValidatorPointForward;
import com.google.android.material.datepicker.MaterialDatePicker;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

import dev.freeturn.client.App;
import dev.freeturn.client.BuildConfig;
import dev.freeturn.client.R;
import dev.freeturn.client.admin.AdminClient;
import dev.freeturn.client.admin.AdminException;
import dev.freeturn.client.admin.InstallerClient;
import dev.freeturn.client.databinding.ActivityClientEditBinding;
import dev.freeturn.client.databinding.DialogInputBinding;
import dev.freeturn.client.model.ClientPatch;
import dev.freeturn.client.model.ClientView;
import dev.freeturn.client.model.ResetPeriod;
import dev.freeturn.client.model.ServerProfile;
import dev.freeturn.client.share.ShareLink;
import dev.freeturn.client.share.WireGuardIdentity;
import dev.freeturn.client.util.Hex;
import dev.freeturn.client.util.Sizes;

/** Создание и редактирование клиента сервера: срок, трафик, устройства, действия обслуживания. */
public final class ClientEditActivity extends AppCompatActivity {
    public static final String EXTRA_SERVER_ID = "server_id";
    public static final String EXTRA_CLIENT_ID = "client_id";

    private static final String STATE_EXPIRY = "expiry";
    private static final long DEFAULT_DAYS = 30;

    private ActivityClientEditBinding b;
    private App app;
    private String serverId;
    @Nullable private String clientId;
    @Nullable private Instant expiry;
    private ResetPeriod resetPeriod = ResetPeriod.NEVER;
    private boolean busy;
    /** Сервер установлен из приложения: клиентов (и их WireGuard-пиры) создаёт установщик. */
    private boolean managed;
    /** Клиент, уже созданный установщиком, но ещё без применённых лимитов (повтор после сбоя). */
    @Nullable private String createdManagedId;
    @Nullable private String loadedName;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        app = App.of(this);
        serverId = getIntent().getStringExtra(EXTRA_SERVER_ID);
        clientId = getIntent().getStringExtra(EXTRA_CLIENT_ID);
        if (serverId == null || app.servers().get(serverId) == null) {
            finish();
            return;
        }
        ServerProfile serverProfile = app.servers().get(serverId);
        managed = serverProfile != null && serverProfile.admin() != null && serverProfile.admin().managed()
                && serverProfile.admin().transport() == dev.freeturn.client.model.AdminSettings.Transport.SSH;
        b = ActivityClientEditBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        InsetsUtil.applyBottom(b.scroll);

        boolean existing = clientId != null;
        b.toolbar.setTitle(existing ? R.string.client_title : R.string.client_title_new);
        b.toolbar.setNavigationOnClickListener(v -> finish());
        b.toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_save) {
                save();
                return true;
            }
            return false;
        });
        b.actions.setVisibility(existing ? View.VISIBLE : View.GONE);
        b.idLayout.setEnabled(!existing);
        b.clientId.setEnabled(!existing);
        b.idLayout.setEndIconVisible(!existing);
        b.idLayout.setEndIconOnClickListener(v -> b.clientId.setText(Hex.randomClientId()));
        if (managed && !existing) {
            // Идентификатор выдаёт установщик вместе с WireGuard-пиром.
            b.idLayout.setVisibility(View.GONE);
        }

        String[] labels = {getString(R.string.reset_never), getString(R.string.reset_daily),
                getString(R.string.reset_weekly), getString(R.string.reset_monthly)};
        b.resetPeriod.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, labels));
        b.resetPeriod.setOnItemClickListener((p, v, pos, id) -> resetPeriod = ResetPeriod.values()[pos]);

        b.expiryLayout.setEndIconOnClickListener(v -> pickDate());
        b.expiry.setOnClickListener(v -> pickDate());
        b.chipPlus7.setOnClickListener(v -> extend(7));
        b.chipPlus30.setOnClickListener(v -> extend(30));
        b.chipPlus90.setOnClickListener(v -> extend(90));
        b.chipPlus365.setOnClickListener(v -> extend(365));
        b.chipNever.setOnClickListener(v -> setExpiry(null));

        b.shareButton.setOnClickListener(v -> share());
        b.resetUsageButton.setOnClickListener(v -> confirm(R.string.client_reset_usage_confirm,
                c -> c.resetUsage(clientId)));
        b.resetDevicesButton.setOnClickListener(v -> confirm(R.string.client_reset_devices_confirm,
                c -> c.resetDevices(clientId)));
        b.deleteButton.setOnClickListener(v -> confirmDelete());

        if (savedInstanceState != null && savedInstanceState.containsKey(STATE_EXPIRY)) {
            long sec = savedInstanceState.getLong(STATE_EXPIRY);
            expiry = sec == 0 ? null : Instant.ofEpochSecond(sec);
            showExpiry();
        }
        if (existing) {
            if (savedInstanceState == null) {
                load();
            }
        } else if (savedInstanceState == null) {
            b.clientId.setText(Hex.randomClientId());
            b.maxDevices.setText("");
            setExpiry(Instant.now().plus(DEFAULT_DAYS, ChronoUnit.DAYS));
            showReset();
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        out.putLong(STATE_EXPIRY, expiry == null ? 0 : expiry.getEpochSecond());
    }

    // ---- состояние формы ---------------------------------------------------------------------------------------

    private void setExpiry(@Nullable Instant value) {
        expiry = value;
        showExpiry();
    }

    private void showExpiry() {
        b.expiry.setText(expiry == null ? getString(R.string.client_expires_never)
                : Formatters.date(this, expiry.getEpochSecond()));
    }

    private void showReset() {
        String[] labels = {getString(R.string.reset_never), getString(R.string.reset_daily),
                getString(R.string.reset_weekly), getString(R.string.reset_monthly)};
        b.resetPeriod.setText(labels[resetPeriod.ordinal()], false);
    }

    private void extend(int days) {
        Instant now = Instant.now();
        Instant base = expiry != null && expiry.isAfter(now) ? expiry : now;
        setExpiry(base.plus(days, ChronoUnit.DAYS));
    }

    private void pickDate() {
        long today = MaterialDatePicker.todayInUtcMilliseconds();
        long selection = expiry == null ? today
                : expiry.atZone(ZoneId.systemDefault()).toLocalDate().atStartOfDay(ZoneOffset.UTC)
                        .toInstant().toEpochMilli();
        MaterialDatePicker<Long> picker = MaterialDatePicker.Builder.datePicker()
                .setTitleText(R.string.client_pick_date)
                .setSelection(selection)
                .setCalendarConstraints(new CalendarConstraints.Builder()
                        .setValidator(DateValidatorPointForward.now()).build())
                .build();
        picker.addOnPositiveButtonClickListener(ms -> {
            LocalDate day = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate();
            setExpiry(day.atTime(23, 59, 59).atZone(ZoneId.systemDefault()).toInstant());
        });
        picker.show(getSupportFragmentManager(), "expiry");
    }

    private void populate(@NonNull ClientView c) {
        loadedName = c.name();
        b.name.setText(c.name());
        b.clientId.setText(c.id());
        b.comment.setText(c.comment());
        setExpiry(c.expiresAt());
        b.trafficLimit.setText(Sizes.bytesToGibInput(c.trafficLimit()));
        resetPeriod = c.resetPeriod();
        showReset();
        b.maxDevices.setText(c.maxDevices() > 0 ? String.valueOf(c.maxDevices()) : "");
        b.bindDevices.setChecked(c.bindDevices());
        b.disabled.setChecked(c.disabled());

        StringBuilder live = new StringBuilder();
        live.append(getString(R.string.client_live_traffic, Formatters.traffic(this, c.trafficUsed(), c.trafficLimit())));
        live.append('\n').append(getString(R.string.client_live_devices,
                c.activeDevices(), c.activeSessions(), c.boundDevices().size()));
        if (c.lastSeen() != null) {
            live.append('\n').append(getString(R.string.client_live_last_seen,
                    Formatters.dateTime(this, c.lastSeen().toEpochMilli())));
        }
        b.liveText.setText(live);
        b.liveCard.setVisibility(View.VISIBLE);
    }

    // ---- операции ----------------------------------------------------------------------------------------------

    private interface Op {
        ClientView run(@NonNull AdminClient client) throws AdminException;
    }

    private void setBusy(boolean value) {
        busy = value;
        b.progress.setVisibility(value ? View.VISIBLE : View.GONE);
    }

    private void load() {
        setBusy(true);
        ServerProfile server = app.servers().get(serverId);
        if (server == null) {
            finish();
            return;
        }
        AdminTask.run(this, app, server, c -> c.getClient(clientId), new AdminTask.Callback<ClientView>() {
            @Override
            public void onSuccess(ClientView value) {
                setBusy(false);
                populate(value);
            }

            @Override
            public void onError(@NonNull AdminException error) {
                setBusy(false);
                AdminTask.showError(ClientEditActivity.this, app, serverId, error, ClientEditActivity.this::load);
            }
        });
    }

    @Nullable
    private ClientPatch readPatch() {
        long traffic;
        try {
            traffic = Sizes.gibToBytes(text(b.trafficLimit));
        } catch (NumberFormatException e) {
            b.trafficLayout.setError(getString(R.string.client_err_traffic));
            return null;
        }
        b.trafficLayout.setError(null);
        int devices = 0;
        String devText = text(b.maxDevices);
        if (!devText.isEmpty()) {
            try {
                devices = Integer.parseInt(devText);
            } catch (NumberFormatException e) {
                devices = -1;
            }
            if (devices < 0 || devices > 1000) {
                b.devicesLayout.setError(getString(R.string.client_err_devices));
                return null;
            }
        }
        b.devicesLayout.setError(null);
        return ClientPatch.builder()
                .name(text(b.name))
                .comment(text(b.comment))
                .disabled(b.disabled.isChecked())
                .expiry(expiry == null ? ClientPatch.Expiry.never() : ClientPatch.Expiry.at(expiry))
                .trafficLimit(traffic)
                .resetPeriod(resetPeriod)
                .maxDevices(devices)
                .bindDevices(b.bindDevices.isChecked())
                .build();
    }

    @NonNull
    private static String text(@NonNull android.widget.EditText e) {
        android.text.Editable t = e.getText();
        return t == null ? "" : t.toString().trim();
    }

    private void save() {
        if (busy) {
            return;
        }
        ServerProfile server = app.servers().get(serverId);
        if (server == null) {
            return;
        }
        if (clientId == null && managed) {
            saveManagedNew(server);
            return;
        }
        final String id = clientId != null ? clientId : text(b.clientId).toLowerCase(java.util.Locale.ROOT);
        if (clientId == null && !Hex.isClientId(id)) {
            b.idLayout.setError(getString(R.string.edit_err_client_id));
            return;
        }
        b.idLayout.setError(null);
        ClientPatch patch = readPatch();
        if (patch == null) {
            return;
        }
        final boolean creating = clientId == null;
        applyPatch(server, id, patch, creating);
    }

    private void applyPatch(@NonNull ServerProfile server, @NonNull String id, @NonNull ClientPatch patch,
                            boolean creating) {
        setBusy(true);
        AdminTask.run(this, app, server,
                c -> creating ? c.createClient(id, patch) : c.updateClient(id, patch),
                new AdminTask.Callback<ClientView>() {
                    @Override
                    public void onSuccess(ClientView value) {
                        setBusy(false);
                        Toast.makeText(ClientEditActivity.this, R.string.client_saved, Toast.LENGTH_SHORT).show();
                        finish();
                    }

                    @Override
                    public void onError(@NonNull AdminException error) {
                        setBusy(false);
                        AdminTask.showError(ClientEditActivity.this, app, serverId, error,
                                ClientEditActivity.this::save);
                    }
                });
    }

    /** Создание клиента на установленном сервере: пир и идентификатор выдаёт установщик, лимиты применяются следом. */
    private void saveManagedNew(@NonNull ServerProfile server) {
        String name = text(b.name);
        if (!InstallerClient.isValidName(name)) {
            b.name.setError(getString(R.string.client_err_managed_name));
            return;
        }
        b.name.setError(null);
        ClientPatch patch = readPatch();
        if (patch == null) {
            return;
        }
        if (createdManagedId != null) {
            applyPatch(server, createdManagedId, patch, false);
            return;
        }
        setBusy(true);
        InstallerTask.run(this, app, server.admin(), BuildConfig.RELEASE_REPO, c -> c.clientAdd(name),
                new AdminTask.Callback<InstallerClient.ClientConfig>() {
                    @Override
                    public void onSuccess(InstallerClient.ClientConfig value) {
                        createdManagedId = value.client.clientId;
                        applyPatch(server, createdManagedId, patch, false);
                    }

                    @Override
                    public void onError(@NonNull AdminException error) {
                        setBusy(false);
                        AdminTask.showError(ClientEditActivity.this, app, serverId, error,
                                ClientEditActivity.this::save);
                    }
                });
    }

    private void confirm(int message, @NonNull Op op) {
        new MaterialAlertDialogBuilder(this)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, (d, w) -> runOp(op))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void runOp(@NonNull Op op) {
        ServerProfile server = app.servers().get(serverId);
        if (busy || server == null) {
            return;
        }
        setBusy(true);
        AdminTask.run(this, app, server, op::run, new AdminTask.Callback<ClientView>() {
            @Override
            public void onSuccess(ClientView value) {
                setBusy(false);
                populate(value);
                Toast.makeText(ClientEditActivity.this, R.string.client_done, Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onError(@NonNull AdminException error) {
                setBusy(false);
                AdminTask.showError(ClientEditActivity.this, app, serverId, error, () -> runOp(op));
            }
        });
    }

    private void confirmDelete() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.client_delete)
                .setMessage(R.string.client_delete_confirm)
                .setPositiveButton(R.string.action_delete, (d, w) -> delete())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void delete() {
        ServerProfile server = app.servers().get(serverId);
        if (busy || server == null || clientId == null) {
            return;
        }
        final String id = clientId;
        setBusy(true);
        AdminTask.Callback<Boolean> done = new AdminTask.Callback<Boolean>() {
            @Override
            public void onSuccess(Boolean value) {
                setBusy(false);
                finish();
            }

            @Override
            public void onError(@NonNull AdminException error) {
                setBusy(false);
                AdminTask.showError(ClientEditActivity.this, app, serverId, error, ClientEditActivity.this::delete);
            }
        };
        if (!managed) {
            deleteViaAdmin(server, id, done);
            return;
        }
        // Клиент установщика удаляется вместе с WireGuard-пиром; иначе — обычное удаление записи.
        InstallerTask.run(this, app, server.admin(), BuildConfig.RELEASE_REPO, c -> {
            InstallerClient.ClientInfo info = c.findByClientId(id);
            if (info == null) {
                return Boolean.FALSE;
            }
            c.clientRemove(info.name);
            return Boolean.TRUE;
        }, new AdminTask.Callback<Boolean>() {
            @Override
            public void onSuccess(Boolean removed) {
                if (removed) {
                    done.onSuccess(Boolean.TRUE);
                } else {
                    deleteViaAdmin(server, id, done);
                }
            }

            @Override
            public void onError(@NonNull AdminException error) {
                done.onError(error);
            }
        });
    }

    private void deleteViaAdmin(@NonNull ServerProfile server, @NonNull String id,
                                @NonNull AdminTask.Callback<Boolean> callback) {
        AdminTask.run(this, app, server, c -> {
            c.deleteClient(id);
            return Boolean.TRUE;
        }, callback);
    }

    /**
     * Ссылка для пользователя: профиль сервера с идентификатором этого клиента и, при необходимости, его
     * собственным WireGuard-конфигом. Административные данные в ссылку не попадают.
     */
    private void share() {
        ServerProfile server = app.servers().get(serverId);
        if (server == null || clientId == null) {
            return;
        }
        if (!managed) {
            showShareDialog(server, "");
            return;
        }
        // У клиента установщика собственный WireGuard-пир. Ищем его по идентификатору: отображаемое имя
        // администратор мог изменить. Конфиг владельца не подставляется никогда.
        final String id = clientId;
        setBusy(true);
        InstallerTask.run(this, app, server.admin(), BuildConfig.RELEASE_REPO, c -> {
                    InstallerClient.ClientInfo info = c.findByClientId(id);
                    return info == null ? "" : c.clientConf(info.name).wgConfig;
                },
                new AdminTask.Callback<String>() {
                    @Override
                    public void onSuccess(String wgConfig) {
                        setBusy(false);
                        showShareDialog(server, wgConfig);
                    }

                    @Override
                    public void onError(@NonNull AdminException error) {
                        setBusy(false);
                        AdminTask.showError(ClientEditActivity.this, app, serverId, error,
                                ClientEditActivity.this::share);
                    }
                });
    }

    /** @return false, если конфиг не годится для другого пользователя (причина показана) */
    private boolean checkClientWg(@NonNull ServerProfile server, @NonNull String wg) {
        int error = 0;
        if (wg.trim().isEmpty()) {
            error = R.string.client_share_err_wg_empty;
        } else if (WireGuardIdentity.samePeer(server.wgConfig(), wg)) {
            error = R.string.client_share_err_wg_owner;
        }
        if (error == 0) {
            return true;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.client_share)
                .setMessage(error)
                .setPositiveButton(android.R.string.ok, null)
                .show();
        return false;
    }

    private void showShareDialog(@NonNull ServerProfile server, @NonNull String initialWg) {
        DialogInputBinding d = DialogInputBinding.inflate(LayoutInflater.from(this));
        d.inputLayout.setHint(getString(R.string.client_share_wg_hint));
        d.input.setText(initialWg);
        d.input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        d.input.setTypeface(android.graphics.Typeface.MONOSPACE);
        d.input.setMaxLines(10);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.client_share)
                .setMessage(R.string.client_share_message)
                .setView(d.getRoot())
                .setPositiveButton(R.string.action_share, (dlg, w) -> {
                    String wg = text(d.input);
                    if (!checkClientWg(server, wg)) {
                        return;
                    }
                    ServerProfile user = server.toBuilder()
                            .clientId(clientId)
                            .wgConfig(wg)
                            .admin(null)
                            .build();
                    Intent send = new Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, ShareLink.encode(user));
                    startActivity(Intent.createChooser(send, getString(R.string.action_share)));
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
