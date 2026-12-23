package com.openrac.api.model.auth;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.model.auth.Role.Permission;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which role may do what.
 */

@DisplayName("Staff roles")
class RoleTests {
    private static final Map<Role, Set<Permission>> additions = Map.of(
            Role.VIEWER, EnumSet.of(Permission.READ),
            Role.MODERATOR, EnumSet.of(Permission.LIVE_CHAT, Permission.KICK, Permission.MUTE, Permission.NOTICE, Permission.BAN, Permission.NOTES),
            Role.ADMIN, EnumSet.of(Permission.BAN_PERMANENT, Permission.CLOSE_ROOM, Permission.DRAIN, Permission.PERSONAL_DATA,
                    Permission.MANAGE_MODERATORS, Permission.FAIRPLAY_REVIEW, Permission.MODERATE_CLANS),
            Role.OWNER, EnumSet.of(Permission.MANAGE_ADMINS, Permission.SETTINGS, Permission.KEYS));

    @Test
    @DisplayName("Every role holds its own permissions and those of the roles below it")
    void testPermissions() {
        Set<Permission> expected = EnumSet.noneOf(Permission.class);
        for (Role role : List.of(Role.VIEWER, Role.MODERATOR, Role.ADMIN, Role.OWNER)) {
            expected.addAll(additions.get(role));

            for (Permission permission : Permission.values())
                Assertions.assertEquals(expected.contains(permission), role.allows(permission), role + " " + permission);
        }
    }
}
