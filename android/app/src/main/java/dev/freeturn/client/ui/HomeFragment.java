package dev.freeturn.client.ui;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;

import com.google.android.material.slider.Slider;

import java.io.IOException;
import java.util.Collections;
import java.util.List;

import dev.freeturn.client.App;
import dev.freeturn.client.R;
import dev.freeturn.client.core.AccessParser;
import dev.freeturn.client.core.AccessQueryRequest;
import dev.freeturn.client.data.DeviceId;
import dev.freeturn.client.databinding.FragmentHomeBinding;
import dev.freeturn.client.model.AccessInfo;
import dev.freeturn.client.model.AccessProfile;
import dev.freeturn.client.model.DenialReason;
import dev.freeturn.client.model.ServerProfile;
import dev.freeturn.client.vpn.ConnectionState;

/** Главный экран: выбранный сервер, состояние туннеля, кнопка подключения и карточка подписки. */
public final class HomeFragment extends Fragment {
    private FragmentHomeBinding binding;
    private App app;
    private List<ServerProfile> servers = Collections.emptyList();
    @Nullable private ServerProfile selected;
    private ConnectionState state = ConnectionState.IDLE;

    /** Не чаще раза в это время подписка перезапрашивается сама при возврате на экран. */
    private static final long AUTO_REFRESH_INTERVAL_MS = 30_000L;

    private boolean refreshing;
    /** Последняя ручная проверка не получила ответа от сервера {@link #offlineServerId}. */
    private boolean offline;
    @Nullable private String offlineServerId;
    private long lastRefreshAt;
    @Nullable private String lastRefreshServerId;
    private boolean sliderTracking;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentHomeBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        app = App.of(requireContext());
        InsetsUtil.applyBottom(binding.scroll);
        binding.toolbar.setTitle(R.string.app_name);

        binding.serverCard.setOnClickListener(v -> ((MainActivity) requireActivity()).navigateTo(R.id.nav_servers));
        binding.connectButton.setOnClickListener(v -> onConnectClicked());
        binding.vkLoginButton.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), VkLoginActivity.class)));
        binding.subscription.subscriptionRefresh.setOnClickListener(v -> refreshAccess(true));
        binding.streamsSlider.setValueTo(ServerProfile.MAX_STREAMS);
        binding.streamsSlider.addOnChangeListener((slider, value, fromUser) ->
                binding.streamsValue.setText(String.valueOf((int) value)));
        binding.streamsSlider.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
            @Override
            public void onStartTrackingTouch(@NonNull Slider slider) {
                sliderTracking = true;
            }

            @Override
            public void onStopTrackingTouch(@NonNull Slider slider) {
                sliderTracking = false;
                saveStreams((int) slider.getValue());
            }
        });
        binding.importButton.setOnClickListener(v -> ImportFlow.promptForLink((AppCompatActivity) requireActivity()));
        binding.addManualButton.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), ServerEditActivity.class)));

        app.servers().observe().observe(getViewLifecycleOwner(), list -> {
            servers = list;
            render();
            maybeAutoRefresh();
        });
        app.connection().state().observe(getViewLifecycleOwner(), s -> {
            state = s;
            render();
            maybeAutoRefresh();
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        render();
        maybeAutoRefresh();
    }

    private void saveStreams(int value) {
        ServerProfile target = selected;
        if (target == null || target.streams() == value || state.isActive()) {
            return;
        }
        app.io().execute(() -> {
            ServerProfile current = app.servers().get(target.id());
            if (current == null) {
                return;
            }
            try {
                app.servers().save(current.toBuilder().streams(value).build());
            } catch (IOException ignored) {
                // Значение останется прежним: слайдер вернётся к нему при следующей отрисовке.
            }
        });
    }

    private void renderStreams(@NonNull ServerProfile server) {
        int value = Math.max(1, Math.min(ServerProfile.MAX_STREAMS, server.streams()));
        if (!sliderTracking && (int) binding.streamsSlider.getValue() != value) {
            binding.streamsSlider.setValue(value);
        }
        binding.streamsValue.setText(String.valueOf((int) binding.streamsSlider.getValue()));
        // Число потоков фиксируется на время сессии: менять его можно только при выключенном VPN.
        boolean locked = state.isActive();
        binding.streamsSlider.setEnabled(!locked);
        binding.streamsHint.setVisibility(locked ? View.VISIBLE : View.GONE);
    }

    /** Автообновление подписки: при первом показе сервера и не чаще {@link #AUTO_REFRESH_INTERVAL_MS}. */
    private void maybeAutoRefresh() {
        ServerProfile target = selected;
        if (target == null || binding == null) {
            return;
        }
        boolean otherServer = !target.id().equals(lastRefreshServerId);
        if (otherServer || System.currentTimeMillis() - lastRefreshAt >= AUTO_REFRESH_INTERVAL_MS) {
            refreshAccess(false);
        }
    }

    /**
     * Запрашивает профиль подписки напрямую у сервера. Автоматический запрос при неудаче молчит, ручной - показывает
     * красную плашку «Сервер недоступен».
     */
    private void refreshAccess(boolean manual) {
        ServerProfile target = selected;
        if (target == null || refreshing || state.isActive() || target.clientId().isEmpty()) {
            return;
        }
        refreshing = true;
        lastRefreshAt = System.currentTimeMillis();
        lastRefreshServerId = target.id();
        FragmentActivity activity = requireActivity();
        Context appContext = activity.getApplicationContext();
        render();
        app.io().execute(() -> {
            boolean reached = false;
            try {
                String json = app.core().queryAccess(
                        AccessQueryRequest.build(target, DeviceId.get(appContext)), AccessQueryRequest.TIMEOUT_MS);
                AccessProfile profile = AccessParser.parse(json).profile();
                if (profile != null) {
                    app.settings().cacheAccess(target.id(), profile, System.currentTimeMillis());
                }
                reached = true;
            } catch (Exception ignored) {
                // Сервер недоступен или не поддерживает запрос профиля.
            }
            final boolean ok = reached;
            activity.runOnUiThread(() -> {
                refreshing = false;
                if (ok) {
                    offline = false;
                } else if (manual) {
                    offline = true;
                    offlineServerId = target.id();
                }
                if (binding != null) {
                    render();
                }
            });
        });
    }

    private void onConnectClicked() {
        MainActivity host = (MainActivity) requireActivity();
        if (state.isActive()) {
            host.disconnect();
        } else if (selected != null) {
            if (selected.vkLinks().isEmpty() && !app.settings().autoCalls()) {
                android.widget.Toast.makeText(requireContext(), R.string.error_no_vk_links,
                        android.widget.Toast.LENGTH_LONG).show();
                startActivity(new android.content.Intent(requireContext(), ServerEditActivity.class)
                        .putExtra(ServerEditActivity.EXTRA_SERVER_ID, selected.id()));
                return;
            }
            host.connect(selected.id());
        }
    }

    private void render() {
        if (binding == null) {
            return;
        }
        selected = ServerSelection.resolve(servers, app.settings().selectedServerId());
        boolean empty = selected == null;
        binding.emptyCard.setVisibility(empty ? View.VISIBLE : View.GONE);
        binding.serverCard.setVisibility(empty ? View.GONE : View.VISIBLE);
        binding.statusCard.setVisibility(empty ? View.GONE : View.VISIBLE);
        binding.connectButton.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (empty) {
            binding.vkLoginButton.setVisibility(View.GONE);
            binding.subscription.subscriptionCard.setVisibility(View.GONE);
            return;
        }
        binding.serverName.setText(selected.displayName());
        binding.serverPeer.setText(selected.peer());

        // Состояние относится к выбранному серверу только если сервис работает именно с ним.
        boolean mine = state.serverId() == null || state.serverId().equals(selected.id());
        ConnectionState effective = mine ? state : ConnectionState.IDLE;
        renderStatus(effective);
        renderStreams(selected);
        renderSubscription(effective);
    }

    private void renderStatus(@NonNull ConnectionState s) {
        int title;
        String detail = "";
        int button = R.string.action_connect;
        boolean vk = false;
        switch (s.phase()) {
            case CONNECTING:
                title = R.string.status_connecting;
                button = R.string.action_cancel;
                break;
            case CONNECTED:
                title = R.string.status_connected;
                button = R.string.action_disconnect;
                detail = getString(R.string.status_connected_detail,
                        Formatters.uptime(requireContext(), System.currentTimeMillis() - s.connectedSinceMillis()),
                        Formatters.rate(requireContext(), s.rxRate()),
                        Formatters.rate(requireContext(), s.txRate()),
                        s.streams(), s.totalStreams());
                break;
            case AUTH_REQUIRED:
                title = R.string.status_auth_required;
                button = R.string.action_cancel;
                detail = getString(R.string.status_auth_detail);
                vk = true;
                break;
            case ERROR:
                title = R.string.status_error;
                detail = errorText(s);
                break;
            case IDLE:
            default:
                title = R.string.status_disconnected;
                detail = getString(R.string.status_disconnected_detail);
                break;
        }
        binding.statusTitle.setText(title);
        binding.statusDetail.setText(detail);
        binding.statusDetail.setVisibility(detail.isEmpty() ? View.GONE : View.VISIBLE);
        binding.connectButton.setText(button);
        binding.vkLoginButton.setVisibility(vk ? View.VISIBLE : View.GONE);
        binding.statusIcon.setImageResource(s.phase() == ConnectionState.Phase.ERROR
                ? R.drawable.ic_error_24 : R.drawable.ic_shield_24);
        binding.statusIcon.setAlpha(s.phase() == ConnectionState.Phase.CONNECTED ? 1f : 0.6f);
    }

    @NonNull
    private String errorText(@NonNull ConnectionState s) {
        AccessInfo access = s.access();
        if (access.isDenied()) {
            DenialReason reason = access.denial();
            return AccessTexts.title(requireContext(), reason);
        }
        return s.error() == null ? getString(R.string.error_unknown) : s.error();
    }

    private void renderSubscription(@NonNull ConnectionState s) {
        AccessProfile profile = s.access().profile();
        long live = 0;
        long updatedAt = 0;
        if (profile != null && s.phase() == ConnectionState.Phase.CONNECTED) {
            live = s.txTotal() + s.rxTotal();
        }
        if (profile == null && selected != null) {
            profile = app.settings().cachedAccess(selected.id());
            updatedAt = profile == null ? 0 : app.settings().cachedAccessAt(selected.id());
        }
        boolean showOffline = offline && selected != null && selected.id().equals(offlineServerId)
                && s.phase() != ConnectionState.Phase.CONNECTED;
        SubscriptionBinder.bind(binding.subscription, profile, live, updatedAt, showOffline);
        SubscriptionBinder.bindRefresh(binding.subscription, refreshing, !state.isActive());
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }
}
