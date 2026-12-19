package dev.freeturn.client;

import android.app.Application;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatDelegate;

import com.google.android.material.color.DynamicColors;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import dev.freeturn.client.core.CoreBridge;
import dev.freeturn.client.data.AppSettings;
import dev.freeturn.client.data.SecretBox;
import dev.freeturn.client.data.ServerRepository;
import dev.freeturn.client.vpn.CaptchaHost;
import dev.freeturn.client.vpn.ConnectionStore;
import dev.freeturn.client.vpn.LogBuffer;
import dev.freeturn.client.vpn.Notifications;

/**
 * Приложение и его граф зависимостей. Зависимостей мало и они живут весь процесс, поэтому вместо DI-фреймворка
 * здесь простой контейнер: объекты создаются лениво и потокобезопасно.
 */
public final class App extends Application {
    private static final String KEYSTORE_ALIAS = "freeturn.servers.v1";

    private final ExecutorService io = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "freeturn-io");
        t.setDaemon(true);
        return t;
    });

    private volatile AppSettings settings;
    private volatile ServerRepository servers;
    private volatile CoreBridge core;
    private volatile CaptchaHost captcha;
    private final ConnectionStore connection = new ConnectionStore();
    private final LogBuffer logs = new LogBuffer();

    @NonNull
    public static App of(@NonNull android.content.Context context) {
        return (App) context.getApplicationContext();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        DynamicColors.applyToActivitiesIfAvailable(this);
        AppCompatDelegate.setDefaultNightMode(settings().themeMode());
        Notifications.createChannels(this);
    }

    @NonNull
    public AppSettings settings() {
        AppSettings s = settings;
        if (s == null) {
            synchronized (this) {
                if (settings == null) {
                    settings = new AppSettings(this);
                }
                s = settings;
            }
        }
        return s;
    }

    @NonNull
    public ServerRepository servers() {
        ServerRepository r = servers;
        if (r == null) {
            synchronized (this) {
                if (servers == null) {
                    servers = new ServerRepository(this, new SecretBox(KEYSTORE_ALIAS));
                }
                r = servers;
            }
        }
        return r;
    }

    @NonNull
    public CoreBridge core() {
        CoreBridge c = core;
        if (c == null) {
            synchronized (this) {
                if (core == null) {
                    CoreBridge created = new CoreBridge();
                    File stateDir = new File(getFilesDir(), "core");
                    //noinspection ResultOfMethodCallIgnored
                    stateDir.mkdirs();
                    created.init(stateDir.getAbsolutePath());
                    core = created;
                }
                c = core;
            }
        }
        return c;
    }

    @NonNull
    public CaptchaHost captcha() {
        CaptchaHost c = captcha;
        if (c == null) {
            synchronized (this) {
                if (captcha == null) {
                    captcha = new CaptchaHost(this);
                }
                c = captcha;
            }
        }
        return c;
    }

    @NonNull
    public ConnectionStore connection() {
        return connection;
    }

    @NonNull
    public LogBuffer logs() {
        return logs;
    }

    /** Общий пул для блокирующих операций (сеть, диск); главный поток блокировать нельзя. */
    @NonNull
    public ExecutorService io() {
        return io;
    }
}
