package dev.freeturn.client.admin;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;

import dev.freeturn.client.model.AdminSettings;
import dev.freeturn.client.model.ClientPatch;
import dev.freeturn.client.model.ClientView;

/** Администрирование через SSH: команды `server clients ... --json` на самом сервере. */
public final class SshAdminClient implements AdminClient {
    private static final int EXIT_COMMAND_NOT_FOUND = 127;

    private final SshExecutor executor;
    private final SshCommands commands;

    /** Рабочий конструктор. */
    public SshAdminClient(@NonNull AdminSettings settings) {
        this(new JschExecutor(settings), settings);
    }

    SshAdminClient(@NonNull SshExecutor executor, @NonNull AdminSettings settings) {
        this.executor = executor;
        this.commands = new SshCommands(settings.remoteBinary(), settings.clientsFile());
    }

    @NonNull
    @Override
    public List<ClientView> listClients() throws AdminException {
        return ClientViewParser.parseList(run(commands.list()));
    }

    @NonNull
    @Override
    public ClientView getClient(@NonNull String id) throws AdminException {
        return ClientViewParser.parseOne(run(commands.show(id)));
    }

    @NonNull
    @Override
    public ClientView createClient(@Nullable String id, @NonNull ClientPatch patch) throws AdminException {
        if (patch.extendDays() != null || patch.disabled() != null) {
            // add не знает этих полей: создаём клиента, затем применяем остаток патча.
            ClientView created = ClientViewParser.parseOne(run(commands.add(id, withoutLifecycle(patch))));
            return updateClient(created.id(), lifecycleOnly(patch));
        }
        return ClientViewParser.parseOne(run(commands.add(id, patch)));
    }

    @NonNull
    @Override
    public ClientView updateClient(@NonNull String id, @NonNull ClientPatch patch) throws AdminException {
        String last = null;
        String set = commands.set(id, patch);
        if (set != null) {
            last = run(set);
        }
        if (patch.extendDays() != null) {
            last = run(commands.extend(id, patch.extendDays()));
        }
        if (patch.disabled() != null) {
            last = run(commands.enableOrDisable(id, patch.disabled()));
        }
        return last != null ? ClientViewParser.parseOne(last) : getClient(id);
    }

    @Override
    public void deleteClient(@NonNull String id) throws AdminException {
        run(commands.remove(id));
    }

    @NonNull
    @Override
    public ClientView resetUsage(@NonNull String id) throws AdminException {
        return ClientViewParser.parseOne(run(commands.resetUsage(id)));
    }

    @NonNull
    @Override
    public ClientView resetDevices(@NonNull String id) throws AdminException {
        return ClientViewParser.parseOne(run(commands.resetDevices(id)));
    }

    @Override
    public void close() {
        executor.close();
    }

    @NonNull
    private String run(@NonNull String command) throws AdminException {
        SshExecutor.Result r = executor.exec(command);
        if (r.exitCode == 0) {
            return r.stdout;
        }
        if (r.exitCode == EXIT_COMMAND_NOT_FOUND) {
            throw new AdminException(AdminException.Kind.SERVER,
                    "Server binary was not found on the host: " + r.stderr.trim());
        }
        throw ErrorBodies.toException(r.stderr.isEmpty() ? r.stdout : r.stderr, AdminException.Kind.SERVER);
    }

    private static ClientPatch withoutLifecycle(ClientPatch p) {
        return ClientPatch.builder().name(p.name()).comment(p.comment()).expiry(p.expiry())
                .trafficLimit(p.trafficLimit()).resetPeriod(p.resetPeriod()).maxDevices(p.maxDevices())
                .bindDevices(p.bindDevices()).build();
    }

    private static ClientPatch lifecycleOnly(ClientPatch p) {
        return ClientPatch.builder().extendDays(p.extendDays()).disabled(p.disabled()).build();
    }
}
