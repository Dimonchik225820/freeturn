package dev.freeturn.client.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.PopupMenu;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.IOException;

import dev.freeturn.client.App;
import dev.freeturn.client.R;
import dev.freeturn.client.databinding.FragmentServersBinding;
import dev.freeturn.client.model.ServerProfile;
import dev.freeturn.client.share.ShareLink;

/** Список серверов: выбор, редактирование, администрирование, шаринг и удаление. */
public final class ServersFragment extends Fragment implements ServerAdapter.Listener {
    private FragmentServersBinding binding;
    private App app;
    private ServerAdapter adapter;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentServersBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        app = App.of(requireContext());
        adapter = new ServerAdapter(app, this);
        binding.list.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.list.setAdapter(adapter);
        InsetsUtil.applyBottom(binding.list);

        binding.toolbar.setTitle(R.string.nav_servers);
        binding.toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_import) {
                ImportFlow.promptForLink((AppCompatActivity) requireActivity());
                return true;
            }
            return false;
        });
        binding.fabAdd.setOnClickListener(v -> startActivity(new Intent(requireContext(), ServerEditActivity.class)));

        app.servers().observe().observe(getViewLifecycleOwner(), list -> {
            adapter.submitList(list);
            adapter.setSelectedId(selectedId(list));
            binding.empty.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
        });
    }

    @Nullable
    private String selectedId(@NonNull java.util.List<ServerProfile> list) {
        ServerProfile p = ServerSelection.resolve(list, app.settings().selectedServerId());
        return p == null ? null : p.id();
    }

    @Override
    public void onSelect(@NonNull ServerProfile server) {
        app.settings().setSelectedServerId(server.id());
        adapter.setSelectedId(server.id());
        ((MainActivity) requireActivity()).navigateTo(R.id.nav_home);
    }

    @Override
    public void onMore(@NonNull View anchor, @NonNull ServerProfile server) {
        PopupMenu menu = new PopupMenu(requireContext(), anchor);
        menu.inflate(R.menu.server_item);
        menu.getMenu().findItem(R.id.menu_admin).setVisible(server.hasAdmin());
        menu.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.menu_edit) {
                startActivity(new Intent(requireContext(), ServerEditActivity.class)
                        .putExtra(ServerEditActivity.EXTRA_SERVER_ID, server.id()));
            } else if (id == R.id.menu_admin) {
                startActivity(new Intent(requireContext(), AdminClientsActivity.class)
                        .putExtra(AdminClientsActivity.EXTRA_SERVER_ID, server.id()));
            } else if (id == R.id.menu_share) {
                share(server);
            } else if (id == R.id.menu_delete) {
                confirmDelete(server);
            } else {
                return false;
            }
            return true;
        });
        menu.show();
    }

    /** Эта ссылка несёт личные ключи владельца профиля: другому человеку её отдавать нельзя. */
    private void share(@NonNull ServerProfile server) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.server_share_own_title)
                .setMessage(R.string.server_share_own_message)
                .setPositiveButton(R.string.action_share, (d, w) -> sendLink(server))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void sendLink(@NonNull ServerProfile server) {
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, ShareLink.encode(server));
        startActivity(Intent.createChooser(send, getString(R.string.action_share)));
    }

    private void confirmDelete(@NonNull ServerProfile server) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.server_delete_title)
                .setMessage(getString(R.string.server_delete_message, server.displayName()))
                .setPositiveButton(R.string.action_delete, (d, w) -> delete(server))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void delete(@NonNull ServerProfile server) {
        android.content.Context appCtx = requireContext().getApplicationContext();
        app.io().execute(() -> {
            try {
                app.servers().delete(server.id());
                app.settings().forgetServer(server.id());
                if (server.id().equals(app.settings().selectedServerId())) {
                    app.settings().setSelectedServerId(null);
                }
            } catch (IOException e) {
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                        Toast.makeText(appCtx, R.string.error_save_failed, Toast.LENGTH_LONG).show());
            }
        });
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }
}
