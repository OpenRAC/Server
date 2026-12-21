package com.openrac.net.packets.model;

/** Grants are ordered. A host may only remove ordinary players. Election never transfers ownership. */
public enum Roles {
    PLAYER, HOST, CREATOR, ADMIN, OWNER;

    /**
     * @param action Requested operation.
     * @param target Effective role of the subject.
     * @param self Whether both sessions represent the same player.
     * @return Whether the role hierarchy permits this action.
     */

    public boolean permits(Admin.Operation action, Roles target, boolean self) {
        if (self) return false;
        return switch (action) {
            case REPORT -> true;
            case KICK -> compareTo(target) > 0;
            case GRANT -> this == OWNER && target.compareTo(ADMIN) < 0;
            case REVOKE -> this == OWNER && target == ADMIN;
            case BAN_PREFIX -> this == OWNER && target != OWNER;
            default -> compareTo(ADMIN) >= 0 && compareTo(target) > 0;
        };
    }

    /**
     * @param grant Explicit region grant.
     * @param creator Whether the original creator remains present.
     * @param host Whether this player currently hosts the game.
     * @return The strongest applicable role.
     */

    public static Roles resolve(Roles grant, boolean creator, boolean host) {
        if (grant == ADMIN || grant == OWNER) return grant;
        return creator ? CREATOR : host ? HOST : PLAYER;
    }
}
