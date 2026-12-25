package com.openrac.server.game.maps;

import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.utils.IpPrefix;

import java.net.InetAddress;
import java.util.HashMap;
import java.util.Map;

/**
 * Counts the downloads that run, in all and per address, so that they never crowd out the games. An
 * IPv6 /64 counts as one address, as one household holds all of it.
 */

public final class DownloadSlots {
    private final int total;
    private final int perAddress;

    private final Map<String, Integer> addresses = new HashMap<>();
    private int taken;

    /**
     * @param total The most downloads at once.
     * @param perAddress The most of them for one address.
     */

    public DownloadSlots(int total, int perAddress) {
        this.total = total;
        this.perAddress = perAddress;
    }

    /**
     * Takes a slot.
     * @param address Who downloads, or null where connections have no address.
     * @return Whether one was free.
     */

    public synchronized boolean open(InetAddress address) {
        String network = networkOf(address);

        // Both limits hold together.
        if (taken >= total || network != null && addresses.getOrDefault(network, 0) >= perAddress) return false;

        taken++;

        // Only network connections have one.
        if (network != null) addresses.merge(network, 1, Integer::sum);

        return true;
    }

    /**
     * Gives a slot back.
     * @param address The address it was taken for.
     */

    public synchronized void close(InetAddress address) {
        String network = networkOf(address);

        taken--;

        // The last download removes the address altogether.
        if (network != null) addresses.computeIfPresent(network, (key, count) -> count > 1 ? count - 1 : null);
    }

    /**
     * @param address An address, or null.
     * @return What its downloads are counted under, or null.
     */

    private static String networkOf(InetAddress address) {
        // Only network connections have one.
        if (address == null) return null;

        byte[] bytes = address.getAddress();

        return IpPrefix.network(bytes, Math.min(bytes.length * Byte.SIZE, NetworkConstants.IPV6_NETWORK_BITS));
    }
}
