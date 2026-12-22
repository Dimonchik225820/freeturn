package dev.freeturn.client.share;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Личность пира WireGuard — его {@code PrivateKey}. Один ключ на двух устройствах работает только по очереди:
 * сервер держит для пира один endpoint и переключает его на того, кто прислал пакет последним.
 */
public final class WireGuardIdentity {
    private static final Pattern PRIVATE_KEY =
            Pattern.compile("(?m)^\\s*privatekey\\s*=\\s*([A-Za-z0-9+/=]+)\\s*(?:#.*)?$");
    private static final Pattern PRIVATE_KEY_NAME = Pattern.compile("(?im)^(\\s*)privatekey(?=\\s*=)");

    private WireGuardIdentity() {
    }

    /** Приватный ключ из конфига, либо null. Имя параметра регистронезависимо, само значение - нет. */
    @Nullable
    public static String privateKey(@NonNull String config) {
        String normalized = PRIVATE_KEY_NAME.matcher(config).replaceAll("$1privatekey");
        Matcher m = PRIVATE_KEY.matcher(normalized);
        return m.find() ? m.group(1) : null;
    }

    /** true, если оба конфига принадлежат одному и тому же пиру. */
    public static boolean samePeer(@NonNull String first, @NonNull String second) {
        String a = privateKey(first);
        return a != null && a.equals(privateKey(second));
    }
}
