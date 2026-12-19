package dev.freeturn.client.admin;

import androidx.annotation.NonNull;

/** Экранирование аргументов для POSIX-shell: значение целиком в одинарных кавычках. */
final class ShellQuote {
    private ShellQuote() {
    }

    @NonNull
    static String quote(@NonNull String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }
}
