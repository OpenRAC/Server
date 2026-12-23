package com.openrac.common.database.moderation;

import com.openrac.common.database.Sql;
import com.openrac.common.net.packets.model.moderation.Roles;

import java.util.List;

/**
 * The server_roles table: who moderates a single server.
 */

public final class ServerRoleDao {
    private final Sql sql;

    /**
     * @param sql The transaction, or the pool for reads.
     */

    public ServerRoleDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @return Every role, by server and account.
     */

    public List<ServerRoleRow> findAll() {
        return sql.queryAll("SELECT server_scope, account_id, role_name FROM server_roles ORDER BY server_scope, account_id",
                row -> new ServerRoleRow(row.getString(1), row.getLong(2), Roles.valueOf(row.getString(3))));
    }

    /**
     * @param account An account.
     * @return Its roles on every server.
     */

    public List<Roles> findByAccount(long account) {
        return sql.queryAll("SELECT role_name FROM server_roles WHERE account_id = ?", row -> Roles.valueOf(row.getString(1)), account);
    }

    /**
     * @param scope A server registration.
     * @param account An account.
     * @return Its role there, or null.
     */

    public Roles find(String scope, long account) {
        return sql.queryOne("SELECT role_name FROM server_roles WHERE server_scope = ? AND account_id = ?",
                row -> Roles.valueOf(row.getString(1)), scope, account);
    }

    /**
     * @param role A role on a server where its account has none.
     */

    public void insert(ServerRoleRow role) {
        sql.update("INSERT INTO server_roles VALUES (?, ?, ?)", role.scope(), role.account(), role.role().name());
    }

    /**
     * @param scope A server registration.
     * @param account The account that loses its role there.
     */

    public void delete(String scope, long account) {
        sql.update("DELETE FROM server_roles WHERE server_scope = ? AND account_id = ?", scope, account);
    }
}
