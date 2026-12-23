package com.openrac.server.game.moderation;

import com.openrac.common.net.packets.model.moderation.GameModeration.Action;
import com.openrac.common.utils.IpPrefix;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.server.game.session.Session;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Names whom a rule, a record or a decision is about: a verified key, an account, a device, an
 * address or, for a guest without any of them, its session. Addresses are only kept as digests.
 */

public final class SubjectKeys {
    private static final String KEY_PREFIX = "k:";
    private static final String ACCOUNT_PREFIX = "a:";
    private static final String DEVICE_PREFIX = "d:";
    private static final String ADDRESS_PREFIX = "ip:";
    private static final String GUEST_PREFIX = "s:";

    // Session ids start over with the process, unlike this prefix.
    private static final String guestPrefix = GUEST_PREFIX + UUID.randomUUID() + "/";

    private SubjectKeys() {}

    /**
     * Names a player by the strongest identity it has proven.
     * @param session The player.
     * @return Its subject key.
     */

    public static String ofPlayer(Session session) {
        // A verified key follows the player everywhere.
        if (!session.getPlayerKey().isEmpty()) return ofKey(session.getPlayerKey());
        // An older client only has its hub account.
        if (session.getAccountId() > 0) return ACCOUNT_PREFIX + session.getAccountId();
        // A guest is known by its device.
        if (!session.getInstallId().isEmpty()) return DEVICE_PREFIX + session.getInstallId();

        return guestPrefix + session.getId();
    }

    /**
     * @param playerKey A verified player key.
     * @return Its subject key.
     */

    public static String ofKey(String playerKey) {
        return KEY_PREFIX + playerKey;
    }

    /**
     * Names what an action on a player applies to: its address, its device or the player itself.
     * @param target The player.
     * @param action The action.
     * @return The subject key, empty when the player has no such identity.
     */

    public static String of(Session target, Action action) {
        return switch (action) {
            case NETWORK, IP -> ofAddress(target.getChannel().remoteAddress(), action == Action.IP);
            case DEVICE -> target.getInstallId().isEmpty() ? "" : DEVICE_PREFIX + target.getInstallId();
            default -> ofPlayer(target);
        };
    }

    /**
     * Names an address or the network around it.
     * @param peer The other end of a connection.
     * @param exact Whether only this address counts, which IPv6 privacy addresses rule out.
     * @return The subject key, empty when there is no such address.
     */

    static String ofAddress(SocketAddress peer, boolean exact) {
        // Local test channels have no address.
        if (!(peer instanceof InetSocketAddress socket) || socket.getAddress() == null) return "";

        byte[] bytes = socket.getAddress().getAddress();
        boolean legacy = bytes.length == 4;

        // One IPv6 household changes its exact address daily.
        if (exact && !legacy) return "";

        // An IPv4 network is a /24, an IPv6 one a /64.
        int bits = !legacy ? 64 : exact ? 32 : 24;

        return ADDRESS_PREFIX + PlayerKeys.hash(IpPrefix.network(bytes, bits));
    }

    /**
     * Lists every subject key a login matches.
     * @param account The verified account, 0 for none.
     * @param playerKey The verified key, empty for none.
     * @param device The device id, empty for none.
     * @param peer The other end of the connection.
     * @param session The session id, 0 before there is one.
     * @return The keys a rule may name.
     */

    public static Set<String> ofLogin(long account, String playerKey, String device, SocketAddress peer, int session) {
        Set<String> subjects = new HashSet<>();

        // Every identity is optional, a guest has few of them.
        if (!playerKey.isEmpty()) subjects.add(ofKey(playerKey));
        // An install id was sent.
        if (!device.isEmpty()) subjects.add(DEVICE_PREFIX + device);
        // It is logged in to an account.
        if (account > 0) subjects.add(ACCOUNT_PREFIX + account);
        // It is connected to this process.
        if (session > 0) subjects.add(guestPrefix + session);

        subjects.add(ofAddress(peer, true));
        subjects.add(ofAddress(peer, false));
        subjects.remove("");

        return subjects;
    }

    /**
     * Reads the verified key out of a subject key.
     * @param subject A subject key.
     * @return The player key, empty for any other subject.
     */

    static String readKey(String subject) {
        return subject.startsWith(KEY_PREFIX) ? subject.substring(KEY_PREFIX.length()) : "";
    }

    /**
     * @param subject A subject key.
     * @return Whether it names a guest session of an earlier run.
     */

    public static boolean isStaleGuest(String subject) {
        return subject.startsWith(GUEST_PREFIX) && !subject.startsWith(guestPrefix);
    }
}
