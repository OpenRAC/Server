package com.openrac.common.net.packets.model.moderation;

import com.openrac.common.system.constants.CapabilityConstants;

/**
 * Who may do what in a room, and on a server. The ordinal is the wire byte, so values are only ever
 * appended; {@link #rank()} is the order. A host may only remove ordinary players, and an election
 * never transfers ownership.
 */

public enum Roles {
    PLAYER(0),
    HOST(1), // Runs the room now.
    CREATOR(2), // Opened the room.
    ADMIN(4), // Appointed by the owner.
    OWNER(5), // Runs the server.
    MODERATOR(3); // Appointed by the owner, below ADMIN.

    private final int rank;

    /**
     * @param rank Its place in the order of authority.
     */

    Roles(int rank) {
        this.rank = rank;
    }

    /**
     * @param grant Explicit region grant.
     * @param creator Whether the original creator remains present.
     * @param host Whether this player currently hosts the game.
     * @return The strongest applicable role.
     */

    public static Roles resolve(Roles grant, boolean creator, boolean host) {
        // Staff outrank everybody a room makes by itself.
        if (grant.rank >= MODERATOR.rank) return grant;

        // The creator keeps its say after handing the match over.
        if (creator) return CREATOR;

        return host ? HOST : PLAYER;
    }

    /**
     * @param action Requested operation.
     * @param target Effective role of the subject.
     * @param self Whether both sessions represent the same player.
     * @return Whether the role hierarchy permits this action.
     */

    public boolean permits(GameOperation action, Roles target, boolean self) {
        // Nobody moderates itself.
        if (self) return false;

        return switch (action) {
            // Internal observations are never client operations.
            case LOCAL_AUDIT -> false;
            case REPORT -> true;
            case KICK -> rank > target.rank;
            // Only the owner appoints, and never another owner.
            case GRANT -> this == OWNER && target.rank < ADMIN.rank;
            case REVOKE -> this == OWNER && target == ADMIN;
            // A network ban may hit bystanders, so it stays with the owner.
            case BAN_PREFIX -> this == OWNER && target != OWNER;
            default -> rank >= MODERATOR.rank && rank > target.rank;
        };
    }

    /**
     * @param other Additional grant.
     * @return The stronger of two roles.
     */

    public Roles strongest(Roles other) {
        return rank >= other.rank ? this : other;
    }

    /**
     * @param extensions Negotiated HELLO word.
     * @return A role the reader accepts.
     */

    public int wire(int extensions) {
        // Older readers reject the entire roster above OWNER.
        if (this == MODERATOR && (extensions & CapabilityConstants.EXT_MODERATOR) == 0) return PLAYER.ordinal();

        return ordinal();
    }

    /**
     * @return Authority order independent of the append-only wire byte.
     */

    public int rank() {
        return rank;
    }
}
