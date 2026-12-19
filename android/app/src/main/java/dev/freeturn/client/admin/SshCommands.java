package dev.freeturn.client.admin;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import dev.freeturn.client.model.ClientPatch;

/**
 * Строит команды серверного CLI `server clients ...`. Значения всегда экранируются, флаги передаются
 * в форме {@code --имя=значение}, чтобы значение, начинающееся с «-», не превратилось в другой флаг.
 */
final class SshCommands {
    private final String binary;
    private final String clientsFile;

    SshCommands(@NonNull String binary, @NonNull String clientsFile) {
        this.binary = binary;
        this.clientsFile = clientsFile;
    }

    @NonNull
    String list() {
        return clients("list", "--json");
    }

    @NonNull
    String show(@NonNull String id) {
        return clients("show", ShellQuote.quote(id), "--json");
    }

    @NonNull
    String remove(@NonNull String id) {
        return clients("remove", ShellQuote.quote(id), "--json");
    }

    @NonNull
    String resetUsage(@NonNull String id) {
        return clients("reset-usage", ShellQuote.quote(id), "--json");
    }

    @NonNull
    String resetDevices(@NonNull String id) {
        return clients("reset-devices", ShellQuote.quote(id), "--json");
    }

    @NonNull
    String add(@Nullable String id, @NonNull ClientPatch patch) {
        List<String> parts = new ArrayList<>();
        parts.add("add");
        if (id != null && !id.isEmpty()) {
            parts.add(ShellQuote.quote(id));
        }
        parts.addAll(editFlags(patch));
        parts.add("--json");
        return clients(parts.toArray(new String[0]));
    }

    /** Команда `set`, либо null, если в патче нет полей, которые она умеет менять. */
    @Nullable
    String set(@NonNull String id, @NonNull ClientPatch patch) {
        List<String> flags = editFlags(patch);
        if (flags.isEmpty()) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        parts.add("set");
        parts.add(ShellQuote.quote(id));
        parts.addAll(flags);
        parts.add("--json");
        return clients(parts.toArray(new String[0]));
    }

    @NonNull
    String extend(@NonNull String id, int days) {
        return clients("extend", ShellQuote.quote(id), Integer.toString(days), "--json");
    }

    @NonNull
    String enableOrDisable(@NonNull String id, boolean disabled) {
        return clients(disabled ? "disable" : "enable", ShellQuote.quote(id), "--json");
    }

    @NonNull
    private static List<String> editFlags(@NonNull ClientPatch p) {
        List<String> f = new ArrayList<>();
        if (p.name() != null) {
            f.add(flag("name", p.name()));
        }
        if (p.comment() != null) {
            f.add(flag("comment", p.comment()));
        }
        ClientPatch.Expiry expiry = p.expiry();
        if (expiry != null) {
            f.add(flag("expires", expiry.isNever() ? "never" : expiry.wire()));
        }
        if (p.trafficLimit() != null) {
            f.add(flag("traffic", p.trafficLimit() == 0 ? "unlimited" : p.trafficLimit() + "B"));
        }
        if (p.resetPeriod() != null) {
            f.add(flag("reset", p.resetPeriod().cliValue()));
        }
        if (p.maxDevices() != null) {
            f.add(flag("devices", Integer.toString(p.maxDevices())));
        }
        if (p.bindDevices() != null) {
            f.add(flag("bind", Boolean.toString(p.bindDevices())));
        }
        return f;
    }

    @NonNull
    private static String flag(@NonNull String name, @NonNull String value) {
        return ShellQuote.quote("--" + name + "=" + value);
    }

    @NonNull
    private String clients(@NonNull String... args) {
        StringBuilder sb = new StringBuilder("env CLIENTS_FILE=")
                .append(ShellQuote.quote(clientsFile)).append(' ')
                .append(ShellQuote.quote(binary)).append(" clients");
        for (String a : args) {
            sb.append(' ').append(a);
        }
        return sb.toString();
    }
}
