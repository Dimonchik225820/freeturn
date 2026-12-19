package dev.freeturn.client.admin;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.Closeable;
import java.util.List;

import dev.freeturn.client.model.ClientPatch;
import dev.freeturn.client.model.ClientView;

/**
 * Управление клиентами сервера. Реализации блокирующие: вызывать только вне главного потока.
 * Транспорт (SSH или REST) скрыт за интерфейсом, поведение и ошибки одинаковы.
 */
public interface AdminClient extends Closeable {

    @NonNull
    List<ClientView> listClients() throws AdminException;

    @NonNull
    ClientView getClient(@NonNull String id) throws AdminException;

    /** @param id желаемый ID; null - сервер сгенерирует сам */
    @NonNull
    ClientView createClient(@Nullable String id, @NonNull ClientPatch patch) throws AdminException;

    @NonNull
    ClientView updateClient(@NonNull String id, @NonNull ClientPatch patch) throws AdminException;

    void deleteClient(@NonNull String id) throws AdminException;

    @NonNull
    ClientView resetUsage(@NonNull String id) throws AdminException;

    @NonNull
    ClientView resetDevices(@NonNull String id) throws AdminException;

    /** Освобождает соединения; повторный вызов безопасен. */
    @Override
    void close();
}
