package dev.freeturn.client.ui;

import android.content.Context;
import android.net.Uri;

import androidx.annotation.NonNull;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Чтение приватного SSH-ключа из выбранного пользователем файла с ограничением размера. */
final class KeyFileReader {
    private static final int MAX_BYTES = 64 * 1024;

    private KeyFileReader() {
    }

    /** Блокирующий вызов: выполнять вне главного потока. */
    @NonNull
    static String read(@NonNull Context context, @NonNull Uri uri) throws IOException {
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) {
                throw new IOException("no stream");
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > MAX_BYTES) {
                    throw new IOException("too large");
                }
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
