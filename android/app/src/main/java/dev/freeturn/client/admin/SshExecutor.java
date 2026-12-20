package dev.freeturn.client.admin;

import androidx.annotation.NonNull;

import java.io.Closeable;

/** Выполнение одной команды на удалённом хосте; отделяет логику CLI от конкретной SSH-библиотеки. */
interface SshExecutor extends Closeable {

    /** Результат команды. */
    final class Result {
        final int exitCode;
        final String stdout;
        final String stderr;

        Result(int exitCode, @NonNull String stdout, @NonNull String stderr) {
            this.exitCode = exitCode;
            this.stdout = stdout;
            this.stderr = stderr;
        }
    }

    @NonNull
    Result exec(@NonNull String command) throws AdminException;

    /** Выполняет команду с собственным лимитом времени (установка и обновление занимают минуты). */
    @NonNull
    default Result exec(@NonNull String command, long timeoutMs) throws AdminException {
        return exec(command);
    }

    @Override
    void close();
}
