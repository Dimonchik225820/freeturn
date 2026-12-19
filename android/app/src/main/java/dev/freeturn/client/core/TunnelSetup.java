package dev.freeturn.client.core;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Параметры tun-интерфейса, извлечённые из WG-конфига. */
public final class TunnelSetup {
    private final List<String> addresses;
    private final List<String> dns;
    private final List<String> allowedIps;
    private final int mtu;

    public TunnelSetup(@NonNull String addresses, @NonNull String dns, @NonNull String allowedIps, int mtu) {
        this.addresses = split(addresses);
        this.dns = split(dns);
        this.allowedIps = split(allowedIps);
        this.mtu = mtu;
    }

    public List<String> addresses() { return addresses; }
    public List<String> dns() { return dns; }
    public List<String> allowedIps() { return allowedIps; }
    public int mtu() { return mtu; }

    /** Список через запятую (формат ядра) в список без пустых элементов. */
    @NonNull
    static List<String> split(@NonNull String csv) {
        List<String> out = new ArrayList<>();
        for (String part : csv.split(",")) {
            String s = part.trim();
            if (!s.isEmpty()) {
                out.add(s);
            }
        }
        return Collections.unmodifiableList(out);
    }

    /** Адрес вида "10.8.0.2/32" без маски - хостовый (/32 либо /128). */
    @NonNull
    public static String[] splitCidr(@NonNull String cidr) {
        int slash = cidr.indexOf('/');
        String ip = slash < 0 ? cidr : cidr.substring(0, slash);
        String prefix = slash < 0 ? (ip.indexOf(':') >= 0 ? "128" : "32") : cidr.substring(slash + 1);
        return new String[]{ip, prefix};
    }
}
