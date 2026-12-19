package dev.freeturn.client.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Bundle;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import java.util.ArrayList;
import java.util.List;

import dev.freeturn.client.App;
import dev.freeturn.client.R;
import dev.freeturn.client.databinding.ActivityVkLoginBinding;
import dev.freeturn.client.util.VkCookies;
import dev.freeturn.client.vpn.ConnectionState;
import dev.freeturn.client.vpn.PhysicalNetwork;

/**
 * Вход в VK во встроенном WebView. Кука авторизованной сессии передаётся ядру. Пока экран открыт, процесс
 * привязан к физической сети, чтобы страница входа открывалась в обход собственного туннеля.
 */
public final class VkLoginActivity extends AppCompatActivity {
    private static final String LOGIN_URL = "https://id.vk.ru/account/";
    private static final String[] COOKIE_URLS = {
            "https://id.vk.com", "https://vk.com", "https://login.vk.com", "https://id.vk.ru",
            "https://m.vk.ru", "https://vk.ru", "https://login.vk.ru"
    };

    private ActivityVkLoginBinding b;
    private App app;
    private ConnectivityManager cm;
    private boolean bound;
    private boolean finished;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        app = App.of(this);
        cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        b = ActivityVkLoginBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());

        b.toolbar.setNavigationOnClickListener(v -> cancel());
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (b.web.canGoBack()) {
                    b.web.goBack();
                } else {
                    cancel();
                }
            }
        });

        bindPhysicalNetwork();

        WebSettings s = b.web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(b.web, true);

        b.web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return !"https".equals(request.getUrl().getScheme());
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                b.progress.setVisibility(View.VISIBLE);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                b.progress.setVisibility(View.GONE);
                checkSession();
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                checkSession();
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        android.webkit.WebResourceError error) {
                if (request.isForMainFrame()) {
                    b.message.setText(R.string.vk_login_network_error);
                    b.message.setVisibility(View.VISIBLE);
                }
            }
        });
        if (savedInstanceState == null) {
            b.web.loadUrl(LOGIN_URL);
        } else {
            b.web.restoreState(savedInstanceState);
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        b.web.saveState(out);
    }

    private void bindPhysicalNetwork() {
        Network physical = PhysicalNetwork.find(cm);
        if (physical != null) {
            bound = cm.bindProcessToNetwork(physical);
        }
    }

    private void checkSession() {
        if (finished) {
            return;
        }
        CookieManager cookies = CookieManager.getInstance();
        List<String> headers = new ArrayList<>();
        for (String url : COOKIE_URLS) {
            String c = cookies.getCookie(url);
            if (c != null) {
                headers.add(c);
            }
        }
        String merged = VkCookies.merge(headers);
        if (!VkCookies.hasAuthorizedSession(merged)) {
            return;
        }
        finished = true;
        String agent = b.web.getSettings().getUserAgentString();
        b.progress.setVisibility(View.VISIBLE);
        app.io().execute(() -> {
            boolean ok = true;
            try {
                app.core().setVkSession(merged, agent);
            } catch (Exception e) {
                ok = false;
            }
            final boolean success = ok;
            runOnUiThread(() -> {
                if (success) {
                    Toast.makeText(this, R.string.vk_login_done, Toast.LENGTH_SHORT).show();
                    finish();
                } else {
                    finished = false;
                    b.progress.setVisibility(View.GONE);
                    Toast.makeText(this, R.string.vk_login_failed, Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void cancel() {
        if (app.connection().current().phase() == ConnectionState.Phase.AUTH_REQUIRED) {
            app.core().cancelVkAuth();
        }
        finish();
    }

    @Override
    protected void onDestroy() {
        if (bound) {
            cm.bindProcessToNetwork(null);
        }
        if (b != null) {
            b.web.stopLoading();
            b.web.destroy();
        }
        super.onDestroy();
    }
}
