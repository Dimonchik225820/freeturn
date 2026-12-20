package dev.freeturn.client.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;

import java.util.Collections;
import java.util.List;

import dev.freeturn.client.App;
import dev.freeturn.client.R;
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
        binding.importButton.setOnClickListener(v -> ImportFlow.promptForLink((AppCompatActivity) requireActivity()));
        binding.addManualButton.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), ServerEditActivity.class)));

        app.servers().observe().observe(getViewLifecycleOwner(), list -> {
            servers = list;
            render();
        });
        app.connection().state().observe(getViewLifecycleOwner(), s -> {
            state = s;
            render();
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        render();
    }

    private void onConnectClicked() {
        MainActivity host = (MainActivity) requireActivity();
        if (state.isActive()) {
            host.disconnect();
        } else if (selected != null) {
            if (selected.vkLinks().isEmpty()) {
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
        SubscriptionBinder.bind(binding.subscription, profile, live, updatedAt);
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }
}
