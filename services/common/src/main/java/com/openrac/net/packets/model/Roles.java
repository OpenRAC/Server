package com.openrac.net.packets.model;

/** Wire ordinals are append-only. A host may only remove ordinary players. Election never transfers ownership. */
public enum Roles {
    PLAYER, HOST, CREATOR, ADMIN, OWNER, MODERATOR;

    /** @return Authority order independent of the append-only wire byte. */

    public int rank() {
        return switch (this) {
            case PLAYER -> 0;
            case HOST -> 1;
            case CREATOR -> 2;
            case MODERATOR -> 3;
            case ADMIN -> 4;
            case OWNER -> 5;
        };
    }

    /** @param other Additional grant. @return The stronger of two roles. */

    public Roles strongest(Roles other) {
        return rank() >= other.rank() ? this : other;
    }

    /** @param extensions Negotiated HELLO word. @return A role the reader accepts. */

    public int wire(int extensions) {
        // Older readers reject the entire roster above OWNER.
        if (this == MODERATOR && (extensions & com.openrac.net.NetworkConstants.EXT_MODERATOR) == 0) return PLAYER.ordinal();

        return ordinal();
    }

    /**
     * @param action Requested operation.
     * @param target Effective role of the subject.
     * @param self Whether both sessions represent the same player.
     * @return Whether the role hierarchy permits this action.
     */

    public boolean permits(Admin.Operation action, Roles target, boolean self) {
        if (self) return false;
        return switch (action) {
            // Internal observations are never client operations.
            case LOCAL_AUDIT -> false;
            case REPORT -> true;
            case KICK -> rank() > target.rank();
            case GRANT -> this == OWNER && target.rank() < ADMIN.rank();
            case REVOKE -> this == OWNER && target == ADMIN;
            case BAN_PREFIX -> this == OWNER && target != OWNER;
            default -> rank() >= MODERATOR.rank() && rank() > target.rank();
        };
    }

    /**
     * @param grant Explicit region grant.
     * @param creator Whether the original creator remains present.
     * @param host Whether this player currently hosts the game.
     * @return The strongest applicable role.
     */

    public static Roles resolve(Roles grant, boolean creator, boolean host) {
        if (grant.rank() >= MODERATOR.rank()) return grant;
        return creator ? CREATOR : host ? HOST : PLAYER;
    }
}
