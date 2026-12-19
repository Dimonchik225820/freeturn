package dev.freeturn.client.vpn;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.net.URI;
import java.util.Locale;

/**
 * Невидимый WebView для автоматического решения капчи VK: ядро поднимает локальную страницу
 * (http://127.0.0.1:8765), которая сама проходит проверку. Загружается только этот адрес.
 */
public final class CaptchaHost {
    private static final int LOCAL_PORT = 8765;

    private final Context appContext;
    private final Handler main = new Handler(Looper.getMainLooper());
    @Nullable private WebView webView;
    @Nullable private String loadedUrl;

    public CaptchaHost(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
    }

    /** Ссылка допустима, только если ведёт на локальный решатель ядра. */
    static boolean isLocalCaptchaUrl(@Nullable String url) {
        if (url == null) {
            return false;
        }
        try {
            URI uri = URI.create(url);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            return "http".equalsIgnoreCase(uri.getScheme())
                    && uri.getRawUserInfo() == null
                    && uri.getPort() == LOCAL_PORT
                    && ("127.0.0.1".equals(host) || "localhost".equals(host));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public void show(@NonNull String url) {
        if (!isLocalCaptchaUrl(url)) {
            return;
        }
        main.post(() -> {
            if (url.equals(loadedUrl) && webView != null) {
                return;
            }
            destroy();
            loadedUrl = url;
            webView = create();
            webView.onResume();
            webView.loadUrl(url);
        });
    }

    public void clear() {
        main.post(this::destroy);
    }

    private void destroy() {
        if (webView != null) {
            webView.stopLoading();
            webView.loadUrl("about:blank");
            webView.onPause();
            webView.destroy();
            webView = null;
        }
        loadedUrl = null;
    }

    @SuppressLint("SetJavaScriptEnabled")
    @NonNull
    private WebView create() {
        WebView view = new WebView(appContext);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            view.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_BOUND, false);
        }
        view.getSettings().setJavaScriptEnabled(true);
        view.getSettings().setDomStorageEnabled(true);
        view.getSettings().setAllowContentAccess(false);
        view.getSettings().setAllowFileAccess(false);
        view.getSettings().setUserAgentString(view.getSettings().getUserAgentString().replace("; wv)", ")"));
        view.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
                return !isLocalCaptchaUrl(request.getUrl().toString());
            }
        });
        return view;
    }
}
