package dev.freeturn.client.data;

import android.content.Context;
import android.util.AtomicFile;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import dev.freeturn.client.model.ServerProfile;
import dev.freeturn.client.model.ServerProfileCodec;

/**
 * Хранилище серверов: JSON, зашифрованный {@link SecretBox}, запись атомарная.
 * Потокобезопасно; подписчики получают неизменяемый снимок списка.
 */
public final class ServerRepository {
    private static final String TAG = "ServerRepository";
    private static final String FILE_NAME = "servers.bin";
    private static final int FORMAT_VERSION = 1;

    private final SecretBox box;
    private final AtomicFile file;
    private final File rawFile;
    private final MutableLiveData<List<ServerProfile>> servers = new MutableLiveData<>(Collections.emptyList());
    private final Object lock = new Object();
    private List<ServerProfile> cache = new ArrayList<>();

    public ServerRepository(@NonNull Context context, @NonNull SecretBox box) {
        this.box = box;
        this.rawFile = new File(context.getFilesDir(), FILE_NAME);
        this.file = new AtomicFile(rawFile);
        load();
    }

    @NonNull
    public LiveData<List<ServerProfile>> observe() {
        return servers;
    }

    @NonNull
    public List<ServerProfile> getAll() {
        synchronized (lock) {
            return Collections.unmodifiableList(new ArrayList<>(cache));
        }
    }

    @Nullable
    public ServerProfile get(@Nullable String id) {
        if (id == null) {
            return null;
        }
        synchronized (lock) {
            for (ServerProfile p : cache) {
                if (p.id().equals(id)) {
                    return p;
                }
            }
        }
        return null;
    }

    /** Добавляет новый или заменяет существующий (по id) профиль. */
    public void save(@NonNull ServerProfile profile) throws IOException {
        synchronized (lock) {
            List<ServerProfile> next = new ArrayList<>(cache);
            boolean replaced = false;
            for (int i = 0; i < next.size(); i++) {
                if (next.get(i).id().equals(profile.id())) {
                    next.set(i, profile);
                    replaced = true;
                    break;
                }
            }
            if (!replaced) {
                next.add(profile);
            }
            persist(next);
            cache = next;
            publish();
        }
    }

    public void delete(@NonNull String id) throws IOException {
        synchronized (lock) {
            List<ServerProfile> next = new ArrayList<>(cache);
            if (next.removeIf(p -> p.id().equals(id))) {
                persist(next);
                cache = next;
                publish();
            }
        }
    }

    private void publish() {
        servers.postValue(Collections.unmodifiableList(new ArrayList<>(cache)));
    }

    private void load() {
        synchronized (lock) {
            if (!rawFile.exists()) {
                publish();
                return;
            }
            byte[] plain = null;
            try {
                plain = box.decrypt(file.readFully());
                JSONObject root = new JSONObject(new String(plain, StandardCharsets.UTF_8));
                JSONArray arr = root.optJSONArray("servers");
                List<ServerProfile> loaded = new ArrayList<>();
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        loaded.add(ServerProfileCodec.fromJson(arr.getJSONObject(i), true));
                    }
                }
                cache = loaded;
            } catch (IOException | JSONException e) {
                // Ключ мог пропасть (сброс экрана блокировки, восстановление на другое устройство).
                // Испорченный файл откладываем в сторону, а не стираем: так его можно разобрать вручную.
                Log.e(TAG, "cannot read servers, starting empty", e);
                File aside = new File(rawFile.getParentFile(), FILE_NAME + ".corrupt");
                if (!rawFile.renameTo(aside)) {
                    Log.w(TAG, "cannot move corrupt file aside");
                }
                cache = new ArrayList<>();
            } finally {
                if (plain != null) {
                    SecretBox.wipe(plain);
                }
            }
            publish();
        }
    }

    private void persist(@NonNull List<ServerProfile> profiles) throws IOException {
        byte[] plain = null;
        FileOutputStream out = null;
        try {
            JSONArray arr = new JSONArray();
            for (ServerProfile p : profiles) {
                arr.put(ServerProfileCodec.toJson(p, true));
            }
            JSONObject root = new JSONObject();
            root.put("v", FORMAT_VERSION);
            root.put("servers", arr);
            plain = root.toString().getBytes(StandardCharsets.UTF_8);
            byte[] sealed = box.encrypt(plain);
            out = file.startWrite();
            out.write(sealed);
            file.finishWrite(out);
        } catch (JSONException e) {
            throw new IOException("cannot serialise servers", e);
        } catch (IOException e) {
            if (out != null) {
                file.failWrite(out);
            }
            throw e;
        } finally {
            if (plain != null) {
                SecretBox.wipe(plain);
            }
        }
    }
}
