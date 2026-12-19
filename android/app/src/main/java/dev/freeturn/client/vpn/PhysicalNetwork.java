package dev.freeturn.client.vpn;

import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** Выбор лучшей физической (не VPN) сети с выходом в интернет: Ethernet, затем Wi-Fi, затем сотовая. */
public final class PhysicalNetwork {
    private PhysicalNetwork() {
    }

    @Nullable
    @SuppressWarnings("deprecation")
    public static Network find(@NonNull ConnectivityManager cm) {
        Network best = null;
        int bestRank = Integer.MAX_VALUE;
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            if (caps == null
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                    || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) {
                continue;
            }
            int rank;
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                rank = 0;
            } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                rank = 1;
            } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                rank = 2;
            } else {
                rank = 3;
            }
            if (rank < bestRank) {
                best = n;
                bestRank = rank;
            }
        }
        return best;
    }
}
