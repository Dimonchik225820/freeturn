package dev.freeturn.client.vpn;

import androidx.annotation.NonNull;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Deque;
import java.util.Locale;

/** Кольцевой буфер журнала ядра в памяти (на диск не пишется - в журнале есть адреса и идентификаторы). */
public final class LogBuffer {
    private static final int MAX_LINES = 1000;

    private final Deque<String> lines = new ArrayDeque<>();
    private final SimpleDateFormat stamp = new SimpleDateFormat("HH:mm:ss", Locale.ROOT);

    public synchronized void append(@NonNull String level, @NonNull String message, long unixMillis) {
        if (lines.size() >= MAX_LINES) {
            lines.removeFirst();
        }
        lines.addLast(stamp.format(new Date(unixMillis)) + " " + level.toUpperCase(Locale.ROOT) + " " + message);
    }

    public synchronized void clear() {
        lines.clear();
    }

    @NonNull
    public synchronized String dump() {
        StringBuilder sb = new StringBuilder(lines.size() * 80);
        for (String l : lines) {
            sb.append(l).append('\n');
        }
        return sb.toString();
    }
}
