package dev.freeturn.client.ui;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.fragment.app.Fragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import dev.freeturn.client.App;
import dev.freeturn.client.BuildConfig;
import dev.freeturn.client.R;
import dev.freeturn.client.databinding.FragmentSettingsBinding;

/** Настройки приложения: тема, уведомления, VK-аккаунт, оптимизация батареи, журнал. */
public final class SettingsFragment extends Fragment {
    private static final int[] THEME_MODES = {
            AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
            AppCompatDelegate.MODE_NIGHT_NO,
            AppCompatDelegate.MODE_NIGHT_YES
    };

    private FragmentSettingsBinding binding;
    private App app;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentSettingsBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        app = App.of(requireContext());
        InsetsUtil.applyBottom(binding.scroll);

        binding.rowTheme.title.setText(R.string.settings_theme);
        binding.rowTheme.row.setOnClickListener(v -> chooseTheme());

        binding.switchNotify.setChecked(app.settings().notifySubscription());
        binding.switchNotify.setOnCheckedChangeListener((b, checked) -> app.settings().setNotifySubscription(checked));

        binding.rowVk.title.setText(R.string.settings_vk);
        binding.rowVk.row.setOnClickListener(v -> vkAccount());

        binding.switchAutoCalls.setChecked(app.settings().autoCalls());
        binding.switchAutoCalls.setOnCheckedChangeListener((b, checked) -> onAutoCallsToggled(checked));

        binding.rowBattery.title.setText(R.string.settings_battery);
        binding.rowBattery.summary.setText(R.string.settings_battery_summary);
        binding.rowBattery.row.setOnClickListener(v -> openBatterySettings());

        binding.rowLogs.title.setText(R.string.settings_logs);
        binding.rowLogs.summary.setText(R.string.settings_logs_summary);
        binding.rowLogs.row.setOnClickListener(v -> startActivity(new Intent(requireContext(), LogsActivity.class)));

        binding.rowAbout.title.setText(R.string.settings_about);
        binding.rowAbout.summary.setText(getString(R.string.settings_about_summary,
                BuildConfig.VERSION_NAME, app.core().version()));
        binding.rowAbout.row.setClickable(false);
        refresh();
    }

    @Override
    public void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        if (binding == null) {
            return;
        }
        if (app.settings().autoCalls() && !app.vkToken().has()) {
            // Вход отменён или токен не выдан: авто-режим без токена работать не может.
            app.settings().setAutoCalls(false);
        }
        if (binding.switchAutoCalls.isChecked() != app.settings().autoCalls()) {
            binding.switchAutoCalls.setChecked(app.settings().autoCalls());
        }
        binding.rowTheme.summary.setText(themeLabel(app.settings().themeMode()));
        binding.rowVk.summary.setText(app.core().hasVkSession()
                ? R.string.settings_vk_signed_in : R.string.settings_vk_signed_out);
    }

    /** Включение требует осознанного согласия (риск для аккаунта) и токена VK; отмена возвращает переключатель назад. */
    private void onAutoCallsToggled(boolean checked) {
        if (!checked) {
            app.settings().setAutoCalls(false);
            return;
        }
        if (app.settings().autoCalls()) {
            return;
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.auto_calls_risk_title)
                .setMessage(R.string.auto_calls_risk_message)
                .setPositiveButton(R.string.auto_calls_risk_accept, (d, w) -> enableAutoCalls())
                .setNegativeButton(android.R.string.cancel, (d, w) -> binding.switchAutoCalls.setChecked(false))
                .setOnCancelListener(d -> binding.switchAutoCalls.setChecked(false))
                .show();
    }

    private void enableAutoCalls() {
        app.settings().setAutoCalls(true);
        if (!app.vkToken().has()) {
            startActivity(new Intent(requireContext(), VkLoginActivity.class)
                    .putExtra(VkLoginActivity.EXTRA_REQUEST_TOKEN, true));
        }
    }

    private int themeLabel(int mode) {
        switch (mode) {
            case AppCompatDelegate.MODE_NIGHT_NO:
                return R.string.theme_light;
            case AppCompatDelegate.MODE_NIGHT_YES:
                return R.string.theme_dark;
            default:
                return R.string.theme_system;
        }
    }

    private void chooseTheme() {
        String[] labels = {getString(R.string.theme_system), getString(R.string.theme_light), getString(R.string.theme_dark)};
        int current = 0;
        for (int i = 0; i < THEME_MODES.length; i++) {
            if (THEME_MODES[i] == app.settings().themeMode()) {
                current = i;
            }
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.settings_theme)
                .setSingleChoiceItems(labels, current, (d, which) -> {
                    app.settings().setThemeMode(THEME_MODES[which]);
                    AppCompatDelegate.setDefaultNightMode(THEME_MODES[which]);
                    d.dismiss();
                    refresh();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void vkAccount() {
        if (!app.core().hasVkSession()) {
            startActivity(new Intent(requireContext(), VkLoginActivity.class));
            return;
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.settings_vk)
                .setMessage(R.string.settings_vk_signout_message)
                .setPositiveButton(R.string.settings_vk_signout, (d, w) -> app.io().execute(() -> {
                    try {
                        app.core().clearVkSession();
                        app.vkToken().clear();
                        app.settings().setAutoCalls(false);
                        new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                                android.webkit.CookieManager.getInstance().removeAllCookies(null));
                    } catch (Exception ignored) {
                        // Сессия в любом случае недействительна для UI; ядро повторит запрос входа при необходимости.
                    }
                    if (isAdded()) {
                        requireActivity().runOnUiThread(this::refresh);
                    }
                }))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void openBatterySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        } catch (RuntimeException e) {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", requireContext().getPackageName(), null)));
            } catch (RuntimeException ignored) {
                Toast.makeText(requireContext(), R.string.error_unknown, Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }
}
