package com.openrac.api.model.auth;

import com.openrac.api.net.http.ApiException;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * What an operator may do. Each role also holds everything below it.
 */

public enum Role {
    VIEWER, MODERATOR, ADMIN, OWNER;

    /**
     * One thing a role may allow, with the lowest role that does.
     */

    public enum Permission {
        READ(VIEWER), LIVE_CHAT(MODERATOR), KICK(MODERATOR), MUTE(MODERATOR), NOTICE(MODERATOR), BAN(MODERATOR), NOTES(MODERATOR),
        BAN_PERMANENT(ADMIN), CLOSE_ROOM(ADMIN), DRAIN(ADMIN), PERSONAL_DATA(ADMIN), MANAGE_MODERATORS(ADMIN),
        FAIRPLAY_REVIEW(ADMIN), MODERATE_CLANS(ADMIN), MANAGE_ADMINS(OWNER), SETTINGS(OWNER), KEYS(OWNER);

        private final Role minimum;

        /**
         * @param minimum The lowest role that holds it.
         */

        Permission(Role minimum) {
            this.minimum = minimum;
        }
    }

    /**
     * @param name A role as requests spell it.
     * @return The role.
     */

    public static Role parse(String name) {
        for (Role role : values()) if (role.getWireName().equals(name)) return role;

        throw ApiException.invalid();
    }

    /**
     * @param permission A permission.
     * @return Whether this role holds it.
     */

    public boolean allows(Permission permission) {
        return compareTo(permission.minimum) >= 0;
    }

    /**
     * Refuses the request when this role does not hold a permission.
     * @param permission What the request needs.
     */

    public void require(Permission permission) {
        if (!allows(permission)) throw ApiException.forbidden();
    }

    /**
     * @return Everything this role may do.
     */

    public List<Permission> getPermissions() {
        return Arrays.stream(Permission.values()).filter(this::allows).toList();
    }

    /**
     * @return The role as requests and answers spell it.
     */

    public String getWireName() {
        return name().toLowerCase(Locale.ROOT);
    }
}
