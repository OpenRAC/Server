package com.openrac.api.model.moderation;

import com.openrac.api.model.auth.Role;
import com.openrac.api.net.http.ApiException;

import java.util.Locale;

/**
 * What a ban recognises a player by.
 */

public enum BanTarget {
    ACCOUNT(Role.Permission.BAN, false),
    PLAYER_KEY(Role.Permission.BAN, false),
    IP(Role.Permission.BAN, true),
    DEVICE(Role.Permission.PERSONAL_DATA, true),
    IP_PREFIX(Role.Permission.MANAGE_ADMINS, true);

    private final Role.Permission permission;
    private final boolean personal;

    /**
     * @param permission What an operator needs to ban one.
     * @param personal Whether it says something about the person behind it.
     */

    BanTarget(Role.Permission permission, boolean personal) {
        this.permission = permission;
        this.personal = personal;
    }

    /**
     * @param name A target as requests spell it, in any case.
     * @return The target.
     */

    public static BanTarget parse(String name) {
        for (BanTarget target : values()) if (target.name().equals(name.toUpperCase(Locale.ROOT))) return target;

        throw ApiException.invalid();
    }

    /**
     * @return What an operator needs to ban one.
     */

    public Role.Permission getPermission() {
        return permission;
    }

    /**
     * @return Whether the audit must name the ban rather than its value.
     */

    public boolean isPersonal() {
        return personal;
    }
}
