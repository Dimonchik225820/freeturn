package dev.freeturn.client.ui;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import dev.freeturn.client.App;
import dev.freeturn.client.R;
import dev.freeturn.client.databinding.ActivityMainBinding;
import dev.freeturn.client.model.AccessInfo;
import dev.freeturn.client.model.ServerProfile;
import dev.freeturn.client.share.ShareLink;
import dev.freeturn.client.vpn.TunnelService;

/** Единственная точка входа UI: нижняя навигация, запрос разрешений, импорт ссылок и диалоги отказов. */
public final class MainActivity extends AppCompatActivity {
    private static final String TAG_HOME = "home";
    private static final String TAG_SERVERS = "servers";
    private static final String TAG_ADMIN = "admin";
    private static final String TAG_SETTINGS = "settings";

    private ActivityMainBinding binding;
    private App app;
    @Nullable private String pendingConnectId;

    private final ActivityResultLauncher<Intent> vpnPermission =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                String id = pendingConnectId;
                pendingConnectId = null;
                if (result.getResultCode() == RESULT_OK && id != null) {
                    startTunnel(id);
                } else if (id != null) {
                    Toast.makeText(this, R.string.error_vpn_permission, Toast.LENGTH_LONG).show();
                }
            });

    private final ActivityResultLauncher<String> notificationPermission =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> { });

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        app = App.of(this);
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        binding.bottomNav.setOnItemSelectedListener(item -> {
            int id = item.getItemId();
            if (id == R.id.nav_home) {
                show(TAG_HOME);
            } else if (id == R.id.nav_servers) {
                show(TAG_SERVERS);
            } else if (id == R.id.nav_admin) {
                show(TAG_ADMIN);
            } else if (id == R.id.nav_settings) {
                show(TAG_SETTINGS);
            } else {
                return false;
            }
            return true;
        });
        if (savedInstanceState == null) {
            binding.bottomNav.setSelectedItemId(R.id.nav_home);
            handleIntent(getIntent());
        }

        app.connection().state().observe(this, state -> {
            AccessInfo denial = app.connection().takePendingDenial();
            if (denial != null) {
                showDenial(denial, state.serverId());
            }
        });
    }

    @Override
    protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(@Nullable Intent intent) {
        if (intent == null) {
            return;
        }
        Uri data = intent.getData();
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && data != null
                && ShareLink.SCHEME.equals(data.getScheme())) {
            intent.setData(null);
            ImportFlow.confirm(this, data.toString());
        }
    }

    private void showDenial(@NonNull AccessInfo info, @Nullable String serverId) {
        String clientId = null;
        if (serverId != null) {
            ServerProfile p = app.servers().get(serverId);
            clientId = p == null ? null : p.clientId();
        }
        DenialDialog.show(this, info, clientId);
    }

    private void show(@NonNull String tag) {
        Fragment current = getSupportFragmentManager().findFragmentById(R.id.container);
        if (current != null && tag.equals(current.getTag())) {
            return;
        }
        Fragment next;
        switch (tag) {
            case TAG_SERVERS:
                next = new ServersFragment();
                break;
            case TAG_ADMIN:
                next = new AdminFragment();
                break;
            case TAG_SETTINGS:
                next = new SettingsFragment();
                break;
            case TAG_HOME:
            default:
                next = new HomeFragment();
                break;
        }
        getSupportFragmentManager().beginTransaction()
                .setReorderingAllowed(true)
                .replace(R.id.container, next, tag)
                .commit();
    }

    /** Переключает нижнюю навигацию программно (например, после выбора сервера). */
    public void navigateTo(int menuId) {
        binding.bottomNav.setSelectedItemId(menuId);
    }

    /** Запускает туннель выбранного сервера, при необходимости запрашивая разрешения. */
    public void connect(@NonNull String serverId) {
        requestNotificationPermissionIfNeeded();
        Intent prepare = VpnService.prepare(this);
        if (prepare == null) {
            startTunnel(serverId);
            return;
        }
        pendingConnectId = serverId;
        vpnPermission.launch(prepare);
    }

    public void disconnect() {
        startService(new Intent(this, TunnelService.class).setAction(TunnelService.ACTION_DISCONNECT));
    }

    private void startTunnel(@NonNull String serverId) {
        Intent intent = new Intent(this, TunnelService.class)
                .setAction(TunnelService.ACTION_CONNECT)
                .putExtra(TunnelService.EXTRA_SERVER_ID, serverId);
        ContextCompat.startForegroundService(this, intent);
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS);
        }
    }
}
