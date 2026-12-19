package dev.freeturn.client.ui;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import dev.freeturn.client.App;
import dev.freeturn.client.R;
import dev.freeturn.client.databinding.ItemServerBinding;
import dev.freeturn.client.model.AccessProfile;
import dev.freeturn.client.model.ServerProfile;

/** Список серверов с подсветкой выбранного и меню действий. */
final class ServerAdapter extends ListAdapter<ServerProfile, ServerAdapter.Holder> {

    interface Listener {
        void onSelect(@NonNull ServerProfile server);

        void onMore(@NonNull android.view.View anchor, @NonNull ServerProfile server);
    }

    private static final DiffUtil.ItemCallback<ServerProfile> DIFF = new DiffUtil.ItemCallback<ServerProfile>() {
        @Override
        public boolean areItemsTheSame(@NonNull ServerProfile a, @NonNull ServerProfile b) {
            return a.id().equals(b.id());
        }

        @Override
        public boolean areContentsTheSame(@NonNull ServerProfile a, @NonNull ServerProfile b) {
            return false;
        }
    };

    private final App app;
    private final Listener listener;
    private String selectedId;

    ServerAdapter(@NonNull App app, @NonNull Listener listener) {
        super(DIFF);
        this.app = app;
        this.listener = listener;
    }

    void setSelectedId(String id) {
        selectedId = id;
        notifyItemRangeChanged(0, getItemCount());
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(ItemServerBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder h, int position) {
        ServerProfile s = getItem(position);
        ItemServerBinding b = h.binding;
        android.content.Context ctx = b.getRoot().getContext();
        b.name.setText(s.displayName());
        b.peer.setText(s.peer());

        StringBuilder meta = new StringBuilder(ctx.getString(
                s.tunnelMode() == dev.freeturn.client.model.TunnelMode.AWG ? R.string.mode_awg : R.string.mode_wg));
        AccessProfile cached = app.settings().cachedAccess(s.id());
        if (cached != null) {
            long now = System.currentTimeMillis() / 1000L;
            meta.append(" · ").append(Formatters.daysLeft(ctx, cached, now));
        }
        if (s.hasAdmin()) {
            meta.append(" · ").append(ctx.getString(R.string.server_admin_badge));
        }
        b.meta.setText(meta);

        b.card.setCheckable(true);
        b.card.setChecked(s.id().equals(selectedId));
        b.card.setOnClickListener(v -> listener.onSelect(s));
        b.more.setOnClickListener(v -> listener.onMore(v, s));
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final ItemServerBinding binding;

        Holder(@NonNull ItemServerBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
