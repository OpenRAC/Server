package com.openrac.api;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Explicit grants shared by enforcement and the panel's permission list. */

enum Role {
    VIEWER, MODERATOR, ADMIN, OWNER;

    /** Minimum role for each operation. */

    enum Permission {
        READ(VIEWER), LIVE_CHAT(MODERATOR), KICK(MODERATOR), MUTE(MODERATOR), NOTICE(MODERATOR), BAN(MODERATOR), NOTES(MODERATOR),
        BAN_PERMANENT(ADMIN), CLOSE_ROOM(ADMIN), DRAIN(ADMIN), PERSONAL_DATA(ADMIN), MANAGE_MODERATORS(ADMIN),
        FAIRPLAY_REVIEW(ADMIN), MODERATE_CLANS(ADMIN), MANAGE_ADMINS(OWNER), SETTINGS(OWNER), KEYS(OWNER);

        final Role minimum;

        Permission(Role minimum) {
            this.minimum = minimum;
        }
    }

    static Role parse(String value) {
        for (Role role : values()) if (role.wire().equals(value)) return role;

        throw Problem.invalid();
    }

    boolean allows(Permission permission) {
        return compareTo(permission.minimum) >= 0;
    }

    void require(Permission permission) {
        if (!allows(permission)) throw Problem.forbidden();
    }

    List<Permission> permissions() {
        return Arrays.stream(Permission.values()).filter(this::allows).toList();
    }

    String wire() {
        return name().toLowerCase(Locale.ROOT);
    }
}
