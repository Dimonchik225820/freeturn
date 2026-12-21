package dev.freeturn.client.data;

import android.content.Context;
import android.util.AtomicFile;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Хранилище пользовательского токена VK: зашифровано ключом Android Keystore, запись атомарная. */
public final class VkTokenStore {
    private static final String TAG = "VkTokenStore";
    private static final String FILE_NAME = "vk_token.bin";

    private final SecretBox box;
    private final AtomicFile file;
    private final File rawFile;

    public VkTokenStore(@NonNull Context context, @NonNull SecretBox box) {
        this.box = box;
        this.rawFile = new File(context.getFilesDir(), FILE_NAME);
        this.file = new AtomicFile(rawFile);
    }

    @Nullable
    public synchronized String get() {
        if (!rawFile.exists()) {
            return null;
        }
        byte[] plain = null;
        try {
            plain = box.decrypt(file.readFully());
            String token = new String(plain, StandardCharsets.UTF_8);
            return token.isEmpty() ? null : token;
        } catch (IOException e) {
            Log.w(TAG, "token unreadable, dropping it", e);
            clear();
            return null;
        } finally {
            if (plain != null) {
                SecretBox.wipe(plain);
            }
        }
    }

    public boolean has() {
        return get() != null;
    }

    public synchronized void save(@NonNull String token) throws IOException {
        byte[] plain = token.getBytes(StandardCharsets.UTF_8);
        try {
            byte[] sealed = box.encrypt(plain);
            FileOutputStream out = file.startWrite();
            try {
                out.write(sealed);
                file.finishWrite(out);
            } catch (IOException e) {
                file.failWrite(out);
                throw e;
            }
        } finally {
            SecretBox.wipe(plain);
        }
    }

    public synchronized void clear() {
        file.delete();
    }
}
