package dev.freeturn.client.vpn;

import android.app.Notification;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.BroadcastReceiver;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import dev.freeturn.client.App;
import dev.freeturn.client.R;
import dev.freeturn.client.core.CoreBridge;
import dev.freeturn.client.core.CoreConfigFactory;
import dev.freeturn.client.core.TunnelSetup;
import dev.freeturn.client.data.AppSettings;
import dev.freeturn.client.data.DeviceId;
import dev.freeturn.client.model.AccessAdvisor;
import dev.freeturn.client.model.AccessInfo;
import dev.freeturn.client.model.AccessProfile;
import dev.freeturn.client.model.ServerProfile;
import dev.freeturn.client.data.PrefsCallLedger;
import dev.freeturn.client.ui.Formatters;
import dev.freeturn.client.vk.AutoCallPlanner;
import dev.freeturn.client.vk.AutoCallSession;
import dev.freeturn.client.vk.HttpUrlPoster;
import dev.freeturn.client.vk.VkApiException;
import dev.freeturn.client.vk.VkCallsApi;

/**
 * VPN-сервис: поднимает tun, запускает ядро и следит за ним. Все операции над ядром выполняются
 * на одном рабочем потоке, поэтому подключение, остановка и смена сети не пересекаются.
 * Завершается сам, когда ядро закончило работу (в том числе из-за отказа сервера).
 */
public final class TunnelService extends VpnService {
    public static final String ACTION_CONNECT = "dev.freeturn.client.action.CONNECT";
    public static final String ACTION_DISCONNECT = "dev.freeturn.client.action.DISCONNECT";
    public static final String EXTRA_SERVER_ID = "server_id";

    private static final String TAG = "TunnelService";
    private static final long POLL_PERIOD_MS = 1000;
    private static final int NOTIFICATION_REFRESH_TICKS = 3;
    private static final long RECONNECT_DEBOUNCE_MS = 1500;
    private static final int IDLE_GRACE_TICKS = 10;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "freeturn-core"));
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(
            r -> new Thread(r, "freeturn-poll"));

    private App app;
    private CoreBridge core;
    private ConnectionStore store;
    private AppSettings settings;

    // Состояние ниже меняется только на потоке worker (кроме volatile).
    @Nullable private String serverId;
    @Nullable private ServerProfile server;
    @Nullable private ParcelFileDescriptor tun;
    @Nullable private AutoCallSession autoCalls;
    private boolean coreRunning;
    private long connectedSince;
    @Nullable private AccessProfile announcedProfile;
    private ScheduledFuture<?> pollTask;
    private int tick;
    private ConnectionState.Phase lastNotifiedPhase;

    private volatile Network lastNetwork;
    private volatile long lastReconnectAt;
    @Nullable private ConnectivityManager.NetworkCallback networkCallback;
    @Nullable private BroadcastReceiver screenReceiver;

    /** Запускает (или перезапускает на другой сервер) подключение. Разрешение VPN должно быть уже выдано. */
    public static void connect(@NonNull Context ctx, @NonNull String serverId) {
        Intent i = new Intent(ctx, TunnelService.class).setAction(ACTION_CONNECT).putExtra(EXTRA_SERVER_ID, serverId);
        ContextCompat.startForegroundService(ctx, i);
    }

    public static void disconnect(@NonNull Context ctx) {
        ctx.startService(new Intent(ctx, TunnelService.class).setAction(ACTION_DISCONNECT));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        app = App.of(this);
        core = app.core();
        store = app.connection();
        settings = app.settings();
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_CONNECT.equals(action)) {
            String id = intent.getStringExtra(EXTRA_SERVER_ID);
            enterForeground(getString(R.string.status_connecting));
            worker.execute(() -> connectOnWorker(id));
        } else if (ACTION_DISCONNECT.equals(action)) {
            worker.execute(() -> {
                teardown();
                store.publish(ConnectionState.IDLE);
                leaveForeground();
            });
        } else {
            // Перезапуск системой без команды: без явного действия пользователя VPN не поднимаем.
            stopSelf(startId);
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onRevoke() {
        // Пользователь отозвал разрешение или включил другой VPN.
        worker.execute(() -> {
            teardown();
            store.publish(ConnectionState.IDLE);
            leaveForeground();
        });
        super.onRevoke();
    }

    @Override
    public void onDestroy() {
        scheduler.shutdownNow();
        worker.execute(this::teardown);
        worker.shutdown();
        super.onDestroy();
    }

    // ---- подключение ------------------------------------------------------------------------------------------

    private void connectOnWorker(@Nullable String id) {
        teardown();
        serverId = id;
        server = app.servers().get(id);
        store.publish(ConnectionState.builder(ConnectionState.Phase.CONNECTING).serverId(id).build());
        try {
            ServerProfile profile = server;
            if (profile == null) {
                throw new IllegalStateException(getString(R.string.error_server_missing));
            }
            if (VpnService.prepare(this) != null) {
                throw new IllegalStateException(getString(R.string.error_vpn_permission));
            }
            String defaults = core.defaultConfigJson();
            List<String> links = settings.autoCalls() ? openAutoCalls(profile, defaults) : profile.vkLinks();
            String config = CoreConfigFactory.build(profile, DeviceId.get(this), defaults, links);
            String problem = core.validate(config);
            if (!problem.isEmpty()) {
                throw new IllegalStateException(problem);
            }
            TunnelSetup setup = core.parseTunnel(profile.wgConfig(), profile.mtu());
            tun = buildTun(profile, setup);
            int fd = tun.dup().detachFd(); // ядро закроет свою копию само
            core.start(config, fd, new CoreListener(), this::protect);
            coreRunning = true;
            connectedSince = 0;
            announcedProfile = null;
            tick = 0;
            lastNotifiedPhase = null;
            registerWatchers();
            pollTask = scheduler.scheduleWithFixedDelay(() -> worker.execute(this::poll),
                    POLL_PERIOD_MS, POLL_PERIOD_MS, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            Log.w(TAG, "connect failed", e);
            teardown();
            String message = e.getMessage() == null ? e.toString() : e.getMessage();
            store.publish(ConnectionState.builder(ConnectionState.Phase.ERROR).serverId(id).error(message).build());
            leaveForeground();
        }
    }

    /**
     * Создаёт звонки VK от имени пользователя под нужное число потоков. Выполняется до подъёма tun,
     * поэтому запросы идут по обычной сети.
     */
    @NonNull
    private List<String> openAutoCalls(@NonNull ServerProfile profile, @NonNull String defaultsJson) throws IOException {
        String token = app.vkToken().get();
        if (token == null) {
            throw new IllegalStateException(getString(R.string.error_vk_token_missing));
        }
        int count = AutoCallPlanner.callsFor(profile.streams(), CoreConfigFactory.streamsPerCred(defaultsJson));
        AutoCallSession session = new AutoCallSession(new VkCallsApi(new HttpUrlPoster()),
                new PrefsCallLedger(this), Thread::sleep);
        try {
            List<String> links = session.open(token, count);
            autoCalls = session;
            return links;
        } catch (VkApiException e) {
            if (e.isTokenInvalid()) {
                app.vkToken().clear();
                throw new IllegalStateException(getString(R.string.error_vk_token_invalid), e);
            }
            throw new IllegalStateException(getString(R.string.error_vk_calls_failed,
                    e.getMessage() == null ? "" : e.getMessage()), e);
        } catch (InterruptedException e) {
            session.close();
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
    }

    @NonNull
    private ParcelFileDescriptor buildTun(@NonNull ServerProfile profile, @NonNull TunnelSetup setup)
            throws IOException {
        Builder b = new Builder()
                .setSession(profile.displayName())
                .setMtu(setup.mtu())
                // Ядро читает tun само; блокирующий режим упёрся бы в его же горутину.
                .setBlocking(false);
        for (String addr : setup.addresses()) {
            String[] p = TunnelSetup.splitCidr(addr);
            b.addAddress(p[0], Integer.parseInt(p[1]));
        }
        for (String route : setup.allowedIps()) {
            String[] p = TunnelSetup.splitCidr(route);
            b.addRoute(p[0], Integer.parseInt(p[1]));
        }
        for (String dns : setup.dns()) {
            b.addDnsServer(dns);
        }
        ParcelFileDescriptor pfd = b.establish();
        if (pfd == null) {
            throw new IOException(getString(R.string.error_vpn_permission));
        }
        return pfd;
    }

    /** Останавливает наблюдение и ядро и закрывает tun. Идемпотентно; вызывать на worker. */
    private void teardown() {
        if (pollTask != null) {
            pollTask.cancel(false);
            pollTask = null;
        }
        unregisterWatchers();
        if (coreRunning) {
            coreRunning = false;
            try {
                core.stop();
            } catch (RuntimeException e) {
                Log.w(TAG, "core stop failed", e);
            }
        }
        if (tun != null) {
            try {
                tun.close();
            } catch (IOException e) {
                Log.w(TAG, "tun close failed", e);
            }
            tun = null;
        }
        AutoCallSession calls = autoCalls;
        autoCalls = null;
        if (calls != null) {
            // Завершение звонков ходит в сеть: не задерживаем остановку, журнал добьёт остатки при следующем запуске.
            app.io().execute(calls::close);
        }
        app.captcha().clear();
        Notifications.clearAuthRequired(this);
    }

    // ---- наблюдение -------------------------------------------------------------------------------------------

    private void poll() {
        if (!coreRunning) {
            return;
        }
        long now = System.currentTimeMillis();
        ConnectionState state = core.snapshot(serverId, now, connectedSince);
        if (state.phase() == ConnectionState.Phase.CONNECTED && connectedSince == 0) {
            connectedSince = now;
            app.captcha().clear();
            Notifications.clearAuthRequired(this);
        }
        boolean failed = state.phase() == ConnectionState.Phase.ERROR;
        // IDLE в первые секунды - гонка запуска сессии, а не завершение.
        boolean ended = state.phase() == ConnectionState.Phase.IDLE && (connectedSince > 0 || tick > IDLE_GRACE_TICKS);
        if (failed || ended) {
            finishFromCore(state);
            return;
        }
        store.publish(state);
        rememberAccess(state.access());
        if (tick++ % NOTIFICATION_REFRESH_TICKS == 0 || state.phase() != lastNotifiedPhase) {
            lastNotifiedPhase = state.phase();
            Notifications.updateTunnel(this, tunnelNotification(state));
        }
    }

    /** Ядро завершило работу само: чаще всего это отказ сервера, реже - исчерпаны попытки. */
    private void finishFromCore(@NonNull ConnectionState state) {
        teardown();
        rememberAccess(state.access());
        store.publish(state);
        AccessInfo access = state.access();
        if (access.isDenied()) {
            Notifications.denied(this, access.denial(), access.profile());
        }
        leaveForeground();
    }

    private void rememberAccess(@NonNull AccessInfo access) {
        AccessProfile profile = access.profile();
        if (profile == null || serverId == null) {
            return;
        }
        long nowMillis = System.currentTimeMillis();
        if (announcedProfile == null || profile.serverTime() != announcedProfile.serverTime()) {
            announcedProfile = profile;
            settings.cacheAccess(serverId, profile, nowMillis);
            maybeWarn(profile, nowMillis / 1000);
        }
    }

    private void maybeWarn(@NonNull AccessProfile profile, long nowSeconds) {
        if (!settings.notifySubscription() || serverId == null) {
            return;
        }
        AccessAdvisor.Warning w = AccessAdvisor.pending(profile, nowSeconds);
        if (w == null) {
            return;
        }
        long today = AccessAdvisor.dayStamp(nowSeconds);
        String kind = w.kind().name();
        if (settings.lastWarnedDay(serverId, kind) == today) {
            return;
        }
        settings.setLastWarnedDay(serverId, kind, today);
        Notifications.warning(this, w);
    }

    @NonNull
    private Notification tunnelNotification(@NonNull ConnectionState state) {
        String title = server == null ? getString(R.string.app_name) : server.displayName();
        String text;
        switch (state.phase()) {
            case CONNECTED:
                text = getString(R.string.notif_connected, Formatters.rate(this, state.rxRate()),
                        Formatters.rate(this, state.txRate()));
                break;
            case AUTH_REQUIRED:
                text = getString(R.string.status_auth_required);
                break;
            default:
                text = getString(R.string.status_connecting);
                break;
        }
        return Notifications.tunnel(this, title, text);
    }

    private void enterForeground(@NonNull String text) {
        Notification n = Notifications.tunnel(this, getString(R.string.app_name), text);
        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0;
        ServiceCompat.startForeground(this, Notifications.ID_TUNNEL, n, type);
    }

    private void leaveForeground() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    // ---- сеть и экран -----------------------------------------------------------------------------------------

    private void registerWatchers() {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        lastNetwork = PhysicalNetwork.find(cm);
        applyUnderlying(lastNetwork);
        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(@NonNull Network network) {
                onPhysicalNetworkChanged();
            }

            @Override
            public void onLost(@NonNull Network network) {
                onPhysicalNetworkChanged();
            }
        };
        NetworkRequest req = new NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build();
        cm.registerNetworkCallback(req, networkCallback);

        screenReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                worker.execute(() -> {
                    if (coreRunning) {
                        core.wake();
                    }
                });
            }
        };
        ContextCompat.registerReceiver(this, screenReceiver, new IntentFilter(Intent.ACTION_SCREEN_ON),
                ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    private void unregisterWatchers() {
        if (networkCallback != null) {
            try {
                getSystemService(ConnectivityManager.class).unregisterNetworkCallback(networkCallback);
            } catch (IllegalArgumentException ignored) {
                // уже снят
            }
            networkCallback = null;
        }
        if (screenReceiver != null) {
            try {
                unregisterReceiver(screenReceiver);
            } catch (IllegalArgumentException ignored) {
                // уже снят
            }
            screenReceiver = null;
        }
    }

    private void onPhysicalNetworkChanged() {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        Network best = PhysicalNetwork.find(cm);
        Network previous = lastNetwork;
        lastNetwork = best;
        applyUnderlying(best);
        long now = System.currentTimeMillis();
        boolean changed = best != null && !best.equals(previous);
        if (changed && now - lastReconnectAt > RECONNECT_DEBOUNCE_MS) {
            lastReconnectAt = now;
            worker.execute(() -> {
                if (coreRunning) {
                    core.reconnect();
                }
            });
        }
    }

    private void applyUnderlying(@Nullable Network network) {
        // Без этого система считает трафик VPN безлимитным и не знает, какая сеть под ним.
        setUnderlyingNetworks(network == null ? null : new Network[]{network});
    }

    /** События ядра приходят из горутин Go: только быстрые операции. */
    private final class CoreListener implements CoreBridge.Listener {
        @Override
        public void onCaptcha(@NonNull String url) {
            app.captcha().show(url);
        }

        @Override
        public void onVkAuthRequired() {
            Notifications.authRequired(TunnelService.this);
        }

        @Override
        public void onVkCookiesUpdated(@NonNull String cookies) {
            // Ядро хранит сессию само (SetStateDir); отдельная копия в приложении не нужна.
        }

        @Override
        public void onLog(@NonNull String level, @NonNull String message, long unixMillis) {
            app.logs().append(level, message, unixMillis);
        }
    }
}
