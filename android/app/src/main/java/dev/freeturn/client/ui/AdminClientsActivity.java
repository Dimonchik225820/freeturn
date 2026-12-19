package dev.freeturn.client.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SearchView;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.snackbar.Snackbar;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import dev.freeturn.client.App;
import dev.freeturn.client.R;
import dev.freeturn.client.admin.AdminException;
import dev.freeturn.client.databinding.ActivityAdminClientsBinding;
import dev.freeturn.client.model.ClientStatus;
import dev.freeturn.client.model.ClientView;
import dev.freeturn.client.model.ServerProfile;

/** Админ-панель сервера: список клиентов с поиском, сводкой и переходом к редактированию. */
public final class AdminClientsActivity extends AppCompatActivity implements ClientAdapter.Listener {
    public static final String EXTRA_SERVER_ID = "server_id";

    private ActivityAdminClientsBinding b;
    private App app;
    private String serverId;
    private ClientAdapter adapter;
    private List<ClientView> all = Collections.emptyList();
    private String query = "";
    private boolean loading;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        app = App.of(this);
        serverId = getIntent().getStringExtra(EXTRA_SERVER_ID);
        ServerProfile server = serverId == null ? null : app.servers().get(serverId);
        if (server == null || !server.hasAdmin()) {
            finish();
            return;
        }
        b = ActivityAdminClientsBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());

        b.toolbar.setTitle(getString(R.string.admin_title, server.displayName()));
        b.toolbar.setNavigationOnClickListener(v -> finish());
        adapter = new ClientAdapter(this);
        b.list.setLayoutManager(new LinearLayoutManager(this));
        b.list.setAdapter(adapter);
        InsetsUtil.applyBottom(b.list);
        b.empty.setText(R.string.admin_empty);

        b.refresh.setOnRefreshListener(this::load);
        b.fabAdd.setOnClickListener(v -> startActivity(new Intent(this, ClientEditActivity.class)
                .putExtra(ClientEditActivity.EXTRA_SERVER_ID, serverId)));

        MenuItem searchItem = b.toolbar.getMenu().findItem(R.id.action_search);
        SearchView search = (SearchView) searchItem.getActionView();
        if (search != null) {
            search.setQueryHint(getString(R.string.action_search));
            search.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
                @Override
                public boolean onQueryTextSubmit(String text) {
                    return true;
                }

                @Override
                public boolean onQueryTextChange(String text) {
                    query = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
                    render();
                    return true;
                }
            });
        }
        b.toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_refresh) {
                load();
                return true;
            }
            return false;
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (b != null) {
            load();
        }
    }

    private void load() {
        if (loading) {
            return;
        }
        ServerProfile server = app.servers().get(serverId);
        if (server == null) {
            finish();
            return;
        }
        loading = true;
        b.progress.setVisibility(View.VISIBLE);
        AdminTask.run(this, app, server, client -> client.listClients(), new AdminTask.Callback<List<ClientView>>() {
            @Override
            public void onSuccess(List<ClientView> value) {
                loading = false;
                done();
                all = value;
                render();
            }

            @Override
            public void onError(@NonNull AdminException error) {
                loading = false;
                done();
                Snackbar.make(b.getRoot(), R.string.admin_load_failed, Snackbar.LENGTH_LONG)
                        .setAction(R.string.action_retry, v -> load()).show();
                AdminTask.showError(AdminClientsActivity.this, app, serverId, error, AdminClientsActivity.this::load);
            }
        });
    }

    private void done() {
        b.progress.setVisibility(View.GONE);
        b.refresh.setRefreshing(false);
    }

    private void render() {
        List<ClientView> shown = new ArrayList<>();
        for (ClientView c : all) {
            if (query.isEmpty() || c.displayName().toLowerCase(Locale.ROOT).contains(query)
                    || c.id().contains(query) || c.comment().toLowerCase(Locale.ROOT).contains(query)) {
                shown.add(c);
            }
        }
        Collections.sort(shown, (x, y) -> x.displayName().compareToIgnoreCase(y.displayName()));
        adapter.submitList(shown);
        b.empty.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
        b.empty.setText(all.isEmpty() ? R.string.admin_empty : R.string.admin_no_matches);

        int active = 0;
        int online = 0;
        for (ClientView c : all) {
            if (c.status() == ClientStatus.ACTIVE) {
                active++;
            }
            if (c.activeSessions() > 0) {
                online++;
            }
        }
        b.summary.setVisibility(all.isEmpty() ? View.GONE : View.VISIBLE);
        b.summary.setText(getString(R.string.admin_summary, all.size(), active, online));
    }

    @Override
    public void onClick(@NonNull ClientView client) {
        startActivity(new Intent(this, ClientEditActivity.class)
                .putExtra(ClientEditActivity.EXTRA_SERVER_ID, serverId)
                .putExtra(ClientEditActivity.EXTRA_CLIENT_ID, client.id()));
    }
}
