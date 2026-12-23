package com.openrac.common.net.packets.model.policy;

import com.openrac.common.utils.IpPrefix;
import com.openrac.common.utils.Utils;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * One client as rules see it: the digests of its account, key, device and address.
 */

final class PolicySubject {
    private final Set<String> digests = new HashSet<>();
    private final Map<Integer, String> networks = new HashMap<>(); // Network digests by prefix length, as rules ask.
    private final byte[] address; // Empty for an embedded channel.

    /**
     * @param account Hub account, or zero for a guest.
     * @param root Verified public player key, or empty.
     * @param device Installation identifier, or empty.
     * @param peer Client socket.
     */

    PolicySubject(long account, String root, String device, SocketAddress peer) {
        // An embedded channel has no address to match a network on.
        address = peer instanceof InetSocketAddress remote && remote.getAddress() != null ? remote.getAddress().getAddress() : new byte[0];

        digests.add(SubjectKind.IP.digest(Utils.getAddress(peer)));

        // Guests never inherit another guest's restrictions.
        if (account > 0) digests.add(SubjectKind.ACCOUNT.digest(account));

        // Only a signed login proves a key.
        if (!root.isEmpty()) digests.add(SubjectKind.PLAYER_KEY.digest(root));

        // Older clients send no installation.
        if (!device.isEmpty()) digests.add(SubjectKind.DEVICE.digest(device));
    }

    /**
     * @param rule A rule that applies on this server.
     * @return Whether the rule is about this client.
     */

    boolean matches(PolicyRule rule) {
        return digests.contains(rule.subject()) || isInside(rule);
    }

    /**
     * @param rule A rule, which names a network when it has a prefix length.
     * @return Whether this client's address is in that network.
     */

    private boolean isInside(PolicyRule rule) {
        // An IPv6 prefix says nothing about an IPv4 address.
        if (rule.prefix() <= 0 || rule.prefix() > address.length * Byte.SIZE) return false;

        String network = networks.computeIfAbsent(rule.prefix(), bits -> SubjectKind.IP_PREFIX.digest(IpPrefix.network(address, bits)));

        return network.equals(rule.subject());
    }
}
