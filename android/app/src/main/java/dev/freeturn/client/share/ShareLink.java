package dev.freeturn.client.share;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

import dev.freeturn.client.model.ServerProfile;
import dev.freeturn.client.model.ServerProfileCodec;
import dev.freeturn.client.util.Base64Url;

/**
 * Ссылка-приглашение {@code freeturn://import?d=<base64url(deflate(json))>}.
 * Содержит параметры подключения клиента, но никогда - административные секреты.
 */
public final class ShareLink {
    public static final String SCHEME = "freeturn";
    private static final String PREFIX = SCHEME + "://import?d=";
    private static final int VERSION = 1;
    private static final int MAX_PAYLOAD = 64 * 1024;

    /** Ссылка не распознана или повреждена. */
    public static final class ParseException extends Exception {
        public ParseException(String message, @Nullable Throwable cause) {
            super(message, cause);
        }
    }

    private ShareLink() {
    }

    public static boolean looksLikeLink(@Nullable String text) {
        return text != null && text.trim().regionMatches(true, 0, PREFIX, 0, PREFIX.length());
    }

    @NonNull
    public static String encode(@NonNull ServerProfile profile) {
        try {
            JSONObject json = ServerProfileCodec.toJson(profile, false);
            json.remove("id");
            json.put("v", VERSION);
            byte[] raw = json.toString().getBytes(StandardCharsets.UTF_8);
            return PREFIX + Base64Url.encode(deflate(raw));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Разбирает ссылку в новый профиль (с новым локальным id). */
    @NonNull
    public static ServerProfile decode(@NonNull String link) throws ParseException {
        String text = link.trim();
        if (!looksLikeLink(text)) {
            throw new ParseException("not a freeturn link", null);
        }
        String payload = text.substring(PREFIX.length());
        int amp = payload.indexOf('&');
        if (amp >= 0) {
            payload = payload.substring(0, amp);
        }
        try {
            byte[] raw = inflate(Base64Url.decode(payload));
            JSONObject json = new JSONObject(new String(raw, StandardCharsets.UTF_8));
            int version = json.optInt("v", 0);
            if (version != VERSION) {
                throw new ParseException("unsupported link version " + version, null);
            }
            ServerProfile profile = ServerProfileCodec.fromJson(json, false);
            if (profile.peer().isEmpty() || profile.clientId().isEmpty()) {
                throw new ParseException("link has no peer or client id", null);
            }
            return profile;
        } catch (IllegalArgumentException | JSONException | DataFormatException e) {
            throw new ParseException("malformed link: " + e.getMessage(), e);
        }
    }

    private static byte[] deflate(byte[] raw) {
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION, true);
        try {
            deflater.setInput(raw);
            deflater.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream(raw.length / 2 + 16);
            byte[] buf = new byte[1024];
            while (!deflater.finished()) {
                out.write(buf, 0, deflater.deflate(buf));
            }
            return out.toByteArray();
        } finally {
            deflater.end();
        }
    }

    private static byte[] inflate(byte[] data) throws DataFormatException, ParseException {
        Inflater inflater = new Inflater(true);
        try {
            inflater.setInput(data);
            ByteArrayOutputStream out = new ByteArrayOutputStream(data.length * 3);
            byte[] buf = new byte[2048];
            while (!inflater.finished()) {
                int n = inflater.inflate(buf);
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    throw new ParseException("truncated link", null);
                }
                out.write(buf, 0, n);
                if (out.size() > MAX_PAYLOAD) {
                    throw new ParseException("link payload is too large", null);
                }
            }
            return out.toByteArray();
        } finally {
            inflater.end();
        }
    }
}
