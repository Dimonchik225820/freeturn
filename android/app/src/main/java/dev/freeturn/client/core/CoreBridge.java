package dev.freeturn.client.core;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.freeturn.core.mobile.EventSink;
import com.freeturn.core.mobile.Mobile;
import com.freeturn.core.mobile.Protector;
import com.freeturn.core.mobile.Snapshot;
import com.freeturn.core.mobile.TunnelParams;

import dev.freeturn.client.model.AccessInfo;
import dev.freeturn.client.vpn.ConnectionState;

/**
 * Единственная точка входа в Go-ядро (gomobile). Остальной код приложения с классами ядра не работает,
 * поэтому смена версии ядра затрагивает только этот файл. Вызовы блокирующие - из главного потока их делать нельзя.
 */
public final class CoreBridge {

    /** Колбэки ядра. Приходят из горутин Go: блокировать нельзя. */
    public interface Listener {
        void onCaptcha(@NonNull String url);

        void onVkAuthRequired();

        void onVkCookiesUpdated(@NonNull String cookies);

        void onLog(@NonNull String level, @NonNull String message, long unixMillis);
    }

    private final Object lock = new Object();
    // gomobile хранит только слабые ссылки на реализации интерфейсов - держим сильные.
    @Nullable private EventSink sink;
    @Nullable private Protector protector;

    public void init(@NonNull String stateDir) {
        Mobile.setStateDir(stateDir);
        Mobile.setLogBuffer(false);
    }

    @NonNull
    public String version() {
        return Mobile.version();
    }

    @NonNull
    public String defaultConfigJson() {
        return Mobile.defaultConfigJSON();
    }

    /** Пустая строка - конфиг корректен, иначе текст ошибки. */
    @NonNull
    public String validate(@NonNull String configJson) {
        String err = Mobile.validateConfig(configJson);
        return err == null ? "" : err;
    }

    /**
     * Прямой запрос профиля подписки у сервера без VPN. Блокирующий.
     *
     * @return JSON в формате {@code Snapshot.Access} (разбирается {@link AccessParser}) либо пустая строка
     * @throws Exception сервер не ответил за {@code timeoutMs}
     */
    @NonNull
    public String queryAccess(@NonNull String requestJson, int timeoutMs) throws Exception {
        String json = Mobile.queryAccess(requestJson, timeoutMs);
        return json == null ? "" : json;
    }

    @NonNull
    public TunnelSetup parseTunnel(@NonNull String wgConfig, int mtu) throws Exception {
        TunnelParams p = Mobile.parseTunnelConfig(wgConfig, mtu);
        return new TunnelSetup(p.getAddresses(), p.getDNS(), p.getAllowedIPs(), (int) p.getMTU());
    }

    /**
     * Запускает ядро на уже созданном tun. Дескриптор переходит во владение ядра (оно его закроет).
     *
     * @param socketProtector исключает сокеты ядра из туннеля ({@code VpnService.protect})
     */
    public void start(@NonNull String configJson, int tunFd, @NonNull Listener listener,
                      @NonNull SocketProtector socketProtector) throws Exception {
        synchronized (lock) {
            sink = new EventSink() {
                @Override
                public void onCaptcha(String url, boolean manual) {
                    listener.onCaptcha(url);
                }

                @Override
                public void onState(String state, long streams, long total, String errMsg) {
                    // Состояние читается опросом GetState: он содержит и профиль подписки.
                }

                @Override
                public void onLog(String level, String msg, long unixMillis) {
                    listener.onLog(level, msg, unixMillis);
                }

                @Override
                public void onVKAuthRequired() {
                    listener.onVkAuthRequired();
                }

                @Override
                public void onVKCookiesUpdated(String cookies) {
                    listener.onVkCookiesUpdated(cookies);
                }
            };
            protector = fd -> socketProtector.protect((int) fd);
            Mobile.setEventSink(sink);
            Mobile.setProtect(protector);
            Mobile.startTunnel(configJson, tunFd);
        }
    }

    /** Останавливает ядро и дожидается освобождения ресурсов. Идемпотентно. */
    public void stop() {
        synchronized (lock) {
            Mobile.setEventSink(null);
            Mobile.setProtect(null);
            Mobile.stop();
            sink = null;
            protector = null;
        }
    }

    public void wake() {
        Mobile.wake();
    }

    public void reconnect() {
        Mobile.reconnect();
    }

    /** Текущее состояние ядра, привязанное к серверу {@code serverId}. */
    @NonNull
    public ConnectionState snapshot(@Nullable String serverId, long nowMillis, long sinceMillis) {
        Snapshot s = Mobile.getState();
        ConnectionState.Phase phase = phaseOf(s.getState());
        AccessInfo access = AccessParser.parse(s.getAccess());
        return ConnectionState.builder(phase)
                .serverId(serverId)
                .streams((int) s.getStreams(), (int) s.getTotal())
                .error(emptyToNull(s.getErrMsg()))
                .traffic(s.getTxTotal(), s.getRxTotal(), s.getTxRate(), s.getRxRate())
                .connectedSince(phase == ConnectionState.Phase.CONNECTED ? (sinceMillis > 0 ? sinceMillis : nowMillis) : 0)
                .access(access)
                .build();
    }

    public boolean hasVkSession() {
        return Mobile.hasVKSession();
    }

    public void setVkSession(@NonNull String cookies, @NonNull String userAgent) throws Exception {
        Mobile.setVKSession(cookies, userAgent);
    }

    public void clearVkSession() throws Exception {
        Mobile.clearVKSession();
    }

    public void cancelVkAuth() {
        Mobile.cancelVKAuth();
    }

    @NonNull
    private static ConnectionState.Phase phaseOf(@Nullable String state) {
        if (state == null) {
            return ConnectionState.Phase.IDLE;
        }
        switch (state) {
            case Mobile.StateConnecting:
                return ConnectionState.Phase.CONNECTING;
            case Mobile.StateConnected:
                return ConnectionState.Phase.CONNECTED;
            case Mobile.StateAuthRequired:
                return ConnectionState.Phase.AUTH_REQUIRED;
            case Mobile.StateError:
                return ConnectionState.Phase.ERROR;
            default:
                return ConnectionState.Phase.IDLE;
        }
    }

    @Nullable
    private static String emptyToNull(@Nullable String s) {
        return s == null || s.isEmpty() ? null : s;
    }

    /** Защита сокета от заворачивания в собственный туннель. */
    public interface SocketProtector {
        boolean protect(int fd);
    }
}
