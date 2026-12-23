package com.openrac.api.model.request;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.ModerationConstants;
import com.openrac.common.net.packets.model.moderation.Roles;

import java.util.Locale;
import java.util.Set;

/**
 * A role on one server.
 * @param scope The server's registration.
 * @param account The account.
 * @param role Its role there, player to take one away.
 */

public record ServerRoleRequest(String scope, long account, Roles role) {
    // Hosts and creators come and go with a room.
    private static final Set<Roles> assignable = Set.of(Roles.OWNER, Roles.ADMIN, Roles.MODERATOR, Roles.PLAYER);

    /**
     * @param body A decoded body.
     * @return The role.
     */

    public static ServerRoleRequest parse(RequestBody body) {
        body.requireOnly("scope", "account", "role");
        String name = body.getText("role", ModerationConstants.MAX_SERVER_ROLE_LENGTH);
        Roles role = assignable.stream().filter(candidate -> getWireName(candidate).equals(name)).findFirst().orElseThrow(ApiException::invalid);
        return new ServerRoleRequest(body.getText("scope", ModerationConstants.MAX_SCOPE_LENGTH), body.getId("account"), role);
    }

    /**
     * @return The role as requests spell it.
     */

    public String getRoleName() {
        return getWireName(role);
    }

    /**
     * @param role A role on a server.
     * @return It as requests spell it.
     */

    private static String getWireName(Roles role) {
        return role.name().toLowerCase(Locale.ROOT);
    }
}
