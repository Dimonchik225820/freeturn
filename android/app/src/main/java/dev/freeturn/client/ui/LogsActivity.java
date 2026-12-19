package dev.freeturn.client.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import dev.freeturn.client.App;
import dev.freeturn.client.R;
import dev.freeturn.client.databinding.ActivityLogsBinding;
import dev.freeturn.client.vpn.LogBuffer;

/** Журнал работы ядра с копированием, отправкой и очисткой. */
public final class LogsActivity extends AppCompatActivity {
    private ActivityLogsBinding b;
    private LogBuffer logs;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        logs = App.of(this).logs();
        b = ActivityLogsBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        InsetsUtil.applyBottom(b.scroll);
        b.toolbar.setNavigationOnClickListener(v -> finish());
        b.toolbar.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.action_copy) {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("logs", logs.dump()));
                    Toast.makeText(this, R.string.toast_copied, Toast.LENGTH_SHORT).show();
                }
            } else if (id == R.id.action_share) {
                Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, logs.dump());
                startActivity(Intent.createChooser(send, getString(R.string.action_share)));
            } else if (id == R.id.action_clear) {
                logs.clear();
                render();
            } else {
                return false;
            }
            return true;
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    private void render() {
        String dump = logs.dump();
        b.logText.setText(dump.isEmpty() ? getString(R.string.logs_empty) : dump);
        b.scroll.post(() -> b.scroll.fullScroll(android.view.View.FOCUS_DOWN));
    }
}
