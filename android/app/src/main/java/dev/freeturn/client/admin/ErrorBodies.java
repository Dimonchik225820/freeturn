package dev.freeturn.client.admin;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

/** Разбор тела ошибки {@code {"error":{"code":...,"message":...}}} и сопоставление кодов {@link AdminException.Kind}. */
final class ErrorBodies {
    private ErrorBodies() {
    }

    /**
     * @param fallbackKind вид ошибки, если код не распознан
     * @param raw          тело ответа или stderr; допускается не-JSON
     */
    @NonNull
    static AdminException toException(@Nullable String raw, @NonNull AdminException.Kind fallbackKind) {
        String code = null;
        String message = null;
        if (raw != null) {
            try {
                JSONObject err = new JSONObject(raw.trim()).optJSONObject("error");
                if (err != null) {
                    code = err.optString("code", null);
                    message = err.optString("message", null);
                }
            } catch (org.json.JSONException ignored) {
                message = raw.trim();
            }
        }
        AdminException.Kind kind = fallbackKind;
        if (code != null) {
            switch (code) {
                case "not_found": kind = AdminException.Kind.NOT_FOUND; break;
                case "already_exists": kind = AdminException.Kind.CONFLICT; break;
                case "invalid_request":
                case "too_large": kind = AdminException.Kind.INVALID; break;
                case "unauthorized": kind = AdminException.Kind.AUTH; break;
                default: break;
            }
        }
        if (message == null || message.isEmpty()) {
            message = kind.name();
        }
        return new AdminException(kind, message);
    }
}
