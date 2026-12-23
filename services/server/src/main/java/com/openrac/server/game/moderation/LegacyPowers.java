package com.openrac.server.game.moderation;

import com.openrac.common.net.packets.model.moderation.GameOperation;
import com.openrac.common.net.packets.model.moderation.Roles;
import com.openrac.common.utils.IpPrefix;
import com.openrac.server.controllers.HubController;
import com.openrac.server.controllers.RoleController;
import com.openrac.server.game.session.Session;

import java.net.InetSocketAddress;

/**
 * What an older client's PARTY ACTION may do, decided by the hub on a managed region. The game's
 * own admin menu goes by {@link AdminPowers} instead.
 */

public final class LegacyPowers {
    private LegacyPowers() {}

    /**
     * Tells whether a player may take an action against another one.
     * @param actor The acting player.
     * @param target The other player.
     * @param operation The action.
     * @return Whether the server passes it on.
     */

    public static boolean isPermitted(Session actor, Session target, GameOperation operation) {
        boolean self = actor == target || actor.getAccountId() > 0 && actor.getAccountId() == target.getAccountId();
        boolean delegation = operation == GameOperation.GRANT || operation == GameOperation.REVOKE;
        Roles rank = delegation ? RoleController.getRole(target) : RoleController.getProtectedRole(target);

        // The ranks decide first, whatever the action needs.
        if (!RoleController.getRole(actor).permits(operation, rank, self)) return false;

        return switch (operation) {
            case KICK -> actor.getParty() != null && actor.getParty() == target.getParty();
            case REPORT -> !SubjectKeys.ofPlayer(actor).equals(SubjectKeys.ofPlayer(target));
            // Everything else lasts, so only a hub can record it.
            default -> HubController.canModerate() && isPossible(actor, target, operation);
        };
    }

    /**
     * Tells whether a lasting action has what it needs to name its target by.
     * @param actor The acting player.
     * @param target The other player.
     * @param operation A mute, a ban or a grant.
     * @return Whether it can be carried out.
     */

    private static boolean isPossible(Session actor, Session target, GameOperation operation) {
        return switch (operation) {
            case BAN_KEY -> !target.getPlayerKey().isEmpty();
            case BAN_DEVICE -> !target.getInstallId().isEmpty();
            case BAN_PREFIX -> RoleController.getRole(actor) == Roles.OWNER && target.getChannel().remoteAddress() instanceof InetSocketAddress;
            case GRANT -> target.getAccountId() > 0 && RoleController.getRole(target) != Roles.ADMIN;
            case REVOKE -> RoleController.getRole(target) == Roles.ADMIN;
            default -> target.getAccountId() > 0;
        };
    }

    /**
     * Turns the actions a player may take against another one into the bits a roster carries.
     * @param viewer The acting player.
     * @param member The other player.
     * @return A bit per operation, at its ordinal.
     */

    public static int toMask(Session viewer, Session member) {
        int mask = 0;

        for (GameOperation operation : GameOperation.values())
            // The client offers exactly the actions in the mask.
            if (isPermitted(viewer, member, operation)) mask |= 1 << operation.ordinal();

        return mask;
    }

    /**
     * Names what a ban applies to, for the hub alone.
     * @param operation The action.
     * @param target The player.
     * @return The key, device or network, empty for an action on the account.
     */

    public static String getSubject(GameOperation operation, Session target) {
        return switch (operation) {
            case BAN_KEY -> target.getPlayerKey();
            case BAN_DEVICE -> target.getInstallId();
            case BAN_PREFIX -> getNetwork((InetSocketAddress) target.getChannel().remoteAddress());
            default -> "";
        };
    }

    /**
     * @param peer The other end of a connection.
     * @return The network around it: a /24, or a /64 for IPv6.
     */

    private static String getNetwork(InetSocketAddress peer) {
        byte[] address = peer.getAddress().getAddress();

        return IpPrefix.network(address, address.length == 4 ? 24 : 64);
    }
}
