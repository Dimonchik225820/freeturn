package dev.freeturn.client.ui;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.textfield.TextInputLayout;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import dev.freeturn.client.App;
import dev.freeturn.client.R;
import dev.freeturn.client.databinding.ActivityServerEditBinding;
import dev.freeturn.client.model.AdminSettings;
import dev.freeturn.client.model.ServerProfile;
import dev.freeturn.client.model.TunnelMode;
import dev.freeturn.client.util.Hex;

/** Создание и редактирование параметров подключения к серверу. Администрирование настраивается отдельным экраном. */
public final class ServerEditActivity extends AppCompatActivity {
    public static final String EXTRA_SERVER_ID = "server_id";

    private ActivityServerEditBinding b;
    private App app;
    private String serverId;
    private boolean existing;
    @Nullable private AdminSettings existingAdmin;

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
        existingAdmin = existing ? profile.admin() : null;
        b.toolbar.setTitle(existing ? R.string.edit_title : R.string.edit_title_new);
        b.toolbar.setNavigationOnClickListener(v -> finish());
        b.toolbar.setOnMenuItemClickListener(item -> {
            int itemId = item.getItemId();
            if (itemId == R.id.action_save) {
                save();
            } else {
                return false;
            }
            return true;
        });

        b.clientIdLayout.setEndIconOnClickListener(v -> b.clientId.setText(Hex.randomClientId()));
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
    }

    private void clearErrorsOnEdit() {
        TextInputLayout[] layouts = {b.nameLayout, b.peerLayout, b.clientIdLayout, b.linksLayout, b.wgLayout,
                b.mtuLayout, b.streamsLayout, b.obfKeyLayout};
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
    private ServerProfile readForm() {
        boolean ok = true;
        String peer = text(b.peer);
        ok &= require(b.peerLayout, validPeer(peer), R.string.edit_err_peer);
        String clientId = text(b.clientId).toLowerCase(java.util.Locale.ROOT);
        ok &= require(b.clientIdLayout, Hex.isClientId(clientId), R.string.edit_err_client_id);
        List<String> links = splitLinks(text(b.links));
        ok &= require(b.linksLayout, !links.isEmpty() || dev.freeturn.client.App.of(this).settings().autoCalls(),
                R.string.edit_err_links);
        String wg = text(b.wgConfig);
        ok &= require(b.wgLayout, !wg.isEmpty(), R.string.edit_err_wg);
        int mtu = number(b.mtu, -1);
        ok &= require(b.mtuLayout, mtu >= 576 && mtu <= 9000, R.string.edit_err_mtu);
        int streams = number(b.streams, -1);
        ok &= require(b.streamsLayout, streams >= 1 && streams <= ServerProfile.MAX_STREAMS, R.string.edit_err_streams);
        String obfKey = text(b.obfKey);
        ok &= require(b.obfKeyLayout, obfKey.isEmpty() || Hex.isObfKey(obfKey), R.string.edit_err_obf_key);

        if (!ok) {
            return null;
        }
        ServerProfile.Builder builder = serverId == null ? ServerProfile.builder() : ServerProfile.builder(serverId);
        return builder.name(text(b.name)).peer(peer).clientId(clientId).vkLinks(links)
                .tunnelMode(b.tunnelMode.getCheckedButtonId() == R.id.modeAwg ? TunnelMode.AWG : TunnelMode.WG)
                .wgConfig(wg).mtu(mtu).streams(streams)
                .obfProfile(text(b.obfProfile)).obfKey(obfKey)
                .admin(existingAdmin).build();
    }

    // ---- действия ---------------------------------------------------------------------------------------------

    private void save() {
        ServerProfile p = readForm();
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
}
