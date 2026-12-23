package com.openrac.api.service.staff;

import com.openrac.api.database.Storage;
import com.openrac.api.model.auth.StaffPrincipal;
import com.openrac.api.model.message.moderation.ServerRoleResponse;
import com.openrac.api.model.request.ServerRoleRequest;
import com.openrac.api.net.http.ApiException;
import com.openrac.common.database.Sql;
import com.openrac.common.database.moderation.ServerRoleDao;
import com.openrac.common.database.moderation.ServerRoleRow;
import com.openrac.common.net.packets.model.moderation.Roles;
import com.openrac.common.utils.auth.PlayerKeys;

import java.util.List;

/**
 * Gives players a role on one server only.
 */

public final class ServerRoleService {
    private final Storage storage;
    private final AuthorityService authority;

    /**
     * @param storage Keeps the names of role holders reserved.
     * @param authority Knows which accounts exist.
     */

    public ServerRoleService(Storage storage, AuthorityService authority) {
        this.storage = storage;
        this.authority = authority;
    }

    /**
     * @param sql The request's transaction.
     * @return Every role on every server.
     */

    public List<ServerRoleResponse> getRoles(Sql sql) {
        return new ServerRoleDao(sql).findAll().stream().map(role -> new ServerRoleResponse(role.scope(), role.account(), role.role().name())).toList();
    }

    /**
     * @param sql The request's transaction.
     * @param actor The operator, who cannot change its own role.
     * @param request The role.
     */

    public void change(Sql sql, StaffPrincipal actor, ServerRoleRequest request) {
        if (request.account() == actor.id()) throw ApiException.forbidden();

        assign(sql, request.scope(), request.account(), request.role());
        // Whoever holds a role must not lose the name to someone else.
        if (request.role() != Roles.PLAYER) storage.retainAccount(sql, request.account());
    }

    /**
     * Replaces an account's role on one server.
     * @param sql A transaction holding the staff lock.
     * @param scope The server's registration.
     * @param account The account.
     * @param role The new role, player to take one away.
     */

    public void assign(Sql sql, String scope, long account, Roles role) {
        // Hosts and creators come and go with a room.
        if (!PlayerKeys.isValid(scope) || account <= 0 || role == Roles.HOST || role == Roles.CREATOR) throw ApiException.invalid();

        authority.requirePlayer(sql, account);
        ServerRoleDao roles = new ServerRoleDao(sql);
        roles.delete(scope, account);
        // Everyone is a player without a row of their own.
        if (role != Roles.PLAYER) roles.insert(new ServerRoleRow(scope, account, role));
    }
}
