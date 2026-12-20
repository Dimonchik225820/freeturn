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
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;

import dev.freeturn.client.App;
import dev.freeturn.client.R;
import dev.freeturn.client.databinding.FragmentAdminBinding;
import dev.freeturn.client.model.AdminSettings;
import dev.freeturn.client.model.ServerProfile;

/** Вкладка администратора: серверы с настроенным управлением, установка нового сервера и подключение существующего. */
public final class AdminFragment extends Fragment implements ServerAdapter.Listener {
    private FragmentAdminBinding binding;
    private App app;
    private ServerAdapter adapter;
    private List<ServerProfile> all = new ArrayList<>();

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentAdminBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        app = App.of(requireContext());
        adapter = new ServerAdapter(app, this);
        binding.list.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.list.setAdapter(adapter);
        InsetsUtil.applyBottom(binding.list);
        binding.fabAdd.setOnClickListener(v -> showAddChooser());

        app.servers().observe().observe(getViewLifecycleOwner(), list -> {
            all = new ArrayList<>(list);
            List<ServerProfile> administered = new ArrayList<>();
            for (ServerProfile p : list) {
                if (p.hasAdmin()) {
                    administered.add(p);
                }
            }
            adapter.submitList(administered);
            binding.empty.setVisibility(administered.isEmpty() ? View.VISIBLE : View.GONE);
        });
    }

    private void showAddChooser() {
        String[] items = {getString(R.string.admin_tab_install), getString(R.string.admin_tab_connect)};
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.action_add)
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        startActivity(new Intent(requireContext(), ServerInstallActivity.class));
                    } else {
                        chooseServerToConnect();
                    }
                })
                .show();
    }

    /** Подключает администрирование к уже добавленному серверу, у которого оно ещё не настроено. */
    private void chooseServerToConnect() {
        List<ServerProfile> candidates = new ArrayList<>();
        for (ServerProfile p : all) {
            if (!p.hasAdmin()) {
                candidates.add(p);
            }
        }
        if (candidates.isEmpty()) {
            Toast.makeText(requireContext(), R.string.admin_tab_no_candidates, Toast.LENGTH_LONG).show();
            return;
        }
        String[] names = new String[candidates.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = candidates.get(i).displayName();
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.admin_tab_pick_server)
                .setItems(names, (d, which) -> openAccess(candidates.get(which)))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void openAccess(@NonNull ServerProfile server) {
        startActivity(new Intent(requireContext(), ServerAdminActivity.class)
                .putExtra(ServerAdminActivity.EXTRA_SERVER_ID, server.id()));
    }

    @Override
    public void onSelect(@NonNull ServerProfile server) {
        startActivity(new Intent(requireContext(), AdminClientsActivity.class)
                .putExtra(AdminClientsActivity.EXTRA_SERVER_ID, server.id()));
    }

    @Override
    public void onMore(@NonNull View anchor, @NonNull ServerProfile server) {
        PopupMenu menu = new PopupMenu(requireContext(), anchor);
        menu.inflate(R.menu.admin_item);
        AdminSettings admin = server.admin();
        boolean ssh = admin != null && admin.transport() == AdminSettings.Transport.SSH;
        menu.getMenu().findItem(R.id.menu_manage).setVisible(ssh);
        menu.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.menu_clients) {
                onSelect(server);
            } else if (id == R.id.menu_access) {
                openAccess(server);
            } else if (id == R.id.menu_manage) {
                startActivity(new Intent(requireContext(), ServerManageActivity.class)
                        .putExtra(ServerManageActivity.EXTRA_SERVER_ID, server.id()));
            } else if (id == R.id.menu_remove) {
                confirmRemove(server);
            } else {
                return false;
            }
            return true;
        });
        menu.show();
    }

    private void confirmRemove(@NonNull ServerProfile server) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.admin_remove_title)
                .setMessage(R.string.admin_remove_message)
                .setPositiveButton(R.string.action_delete, (d, w) -> {
                    android.content.Context appCtx = requireContext().getApplicationContext();
                    app.io().execute(() -> {
                        ServerProfile current = app.servers().get(server.id());
                        if (current == null) {
                            return;
                        }
                        try {
                            app.servers().save(current.toBuilder().admin(null).build());
                        } catch (java.io.IOException e) {
                            new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                                    Toast.makeText(appCtx, R.string.error_save_failed, Toast.LENGTH_LONG).show());
                        }
                    });
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }
}
