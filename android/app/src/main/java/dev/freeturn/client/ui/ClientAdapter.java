package dev.freeturn.client.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.ColorRes;
import androidx.annotation.NonNull;
import androidx.annotation.StringRes;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import dev.freeturn.client.R;
import dev.freeturn.client.databinding.ItemClientBinding;
import dev.freeturn.client.model.ClientStatus;
import dev.freeturn.client.model.ClientView;

/** Список клиентов сервера в админ-панели. */
final class ClientAdapter extends ListAdapter<ClientView, ClientAdapter.Holder> {

    interface Listener {
        void onClick(@NonNull ClientView client);
    }

    private static final DiffUtil.ItemCallback<ClientView> DIFF = new DiffUtil.ItemCallback<ClientView>() {
        @Override
        public boolean areItemsTheSame(@NonNull ClientView a, @NonNull ClientView b) {
            return a.id().equals(b.id());
        }

        @Override
        public boolean areContentsTheSame(@NonNull ClientView a, @NonNull ClientView b) {
            return false;
        }
    };

    private final Listener listener;

    ClientAdapter(@NonNull Listener listener) {
        super(DIFF);
        this.listener = listener;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(ItemClientBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder h, int position) {
        ClientView c = getItem(position);
        ItemClientBinding b = h.binding;
        Context ctx = b.getRoot().getContext();

        b.name.setText(c.displayName());
        b.id.setText(c.id());

        @StringRes int label;
        @ColorRes int color;
        switch (c.status()) {
            case DISABLED:
                label = R.string.client_status_disabled;
                color = R.color.status_bad;
                break;
            case EXPIRED:
                label = R.string.client_status_expired;
                color = R.color.status_bad;
                break;
            case EXHAUSTED:
                label = R.string.client_status_exhausted;
                color = R.color.status_warn;
                break;
            case ACTIVE:
            default:
                label = c.activeSessions() > 0 ? R.string.client_status_online : R.string.client_status_active;
                color = R.color.status_ok;
                break;
        }
        b.status.setText(label);
        b.status.setChipBackgroundColor(ColorStateList.valueOf(ContextCompat.getColor(ctx, color)));
        b.status.setTextColor(ContextCompat.getColor(ctx, android.R.color.white));

        if (c.trafficLimit() > 0) {
            b.trafficBar.setVisibility(android.view.View.VISIBLE);
            double f = Math.min(1.0, (double) c.trafficUsed() / (double) c.trafficLimit());
            b.trafficBar.setProgressCompat((int) Math.round(f * 1000), false);
        } else {
            b.trafficBar.setVisibility(android.view.View.GONE);
        }
        b.traffic.setText(Formatters.traffic(ctx, c.trafficUsed(), c.trafficLimit()));
        b.meta.setText(ctx.getString(R.string.client_meta, expiryText(ctx, c),
                Formatters.devices(ctx, c.activeDevices(), c.maxDevices())));
        b.card.setOnClickListener(v -> listener.onClick(c));
    }

    @NonNull
    private static String expiryText(@NonNull Context ctx, @NonNull ClientView c) {
        Integer days = c.daysLeft();
        if (days == null) {
            return ctx.getString(R.string.sub_unlimited_time);
        }
        if (c.status() == ClientStatus.EXPIRED || days < 0) {
            return ctx.getString(R.string.sub_expired);
        }
        if (days == 0) {
            return ctx.getString(R.string.sub_less_than_day);
        }
        return ctx.getResources().getQuantityString(R.plurals.days_left, days, days);
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final ItemClientBinding binding;

        Holder(@NonNull ItemClientBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
