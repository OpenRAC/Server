package com.openrac.common.database.staff;

import com.openrac.common.database.Sql;

import java.util.List;

/**
 * The admin_roles table: who may administer the network.
 */

public final class StaffDao {
    private final Sql sql;

    /**
     * @param sql The transaction, or the pool for reads.
     */

    public StaffDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * Makes every administrative change wait its turn, across processes too, until the transaction ends.
     */

    public void lock() {
        sql.exists("SELECT id FROM admin_settings WHERE id = 1 FOR UPDATE");
    }

    /**
     * @param now The time to check expiry against.
     * @return Every operator whose appointment has not ended, by account.
     */

    public List<StaffRow> findAll(long now) {
        return sql.queryAll("""
                SELECT a.id, a.name, r.role_name, p.scopes, p.expires FROM admin_roles r JOIN accounts a ON a.id = r.account_id
                LEFT JOIN staff_policy p ON p.account_id = r.account_id
                WHERE p.expires IS NULL OR p.expires = 0 OR p.expires > ? ORDER BY a.id
                """, row -> new StaffRow(row.getLong(1), row.getString(2), row.getString(3), row.getString(4), row.getLong(5)), now);
    }

    /**
     * @param account An account.
     * @return Its role's name even when it has expired, or null.
     */

    public String findRole(long account) {
        return sql.queryOne("SELECT role_name FROM admin_roles WHERE account_id = ?", row -> row.getString(1), account);
    }

    /**
     * @param account An account.
     * @param now The time to check expiry against.
     * @return Its role's name, or null without a current one.
     */

    public String findActiveRole(long account, long now) {
        return sql.queryOne("""
                SELECT r.role_name FROM admin_roles r LEFT JOIN staff_policy p ON p.account_id = r.account_id
                WHERE r.account_id = ? AND (p.expires IS NULL OR p.expires = 0 OR p.expires > ?)
                """, row -> row.getString(1), account, now);
    }

    /**
     * @param name An account name, in any case.
     * @param now The time to check expiry against.
     * @return What the operator signs in with, or null for everyone else.
     */

    public StaffCredentialRow findCredentials(String name, long now) {
        return sql.queryOne("""
                SELECT a.id, a.name, COALESCE(w.password_hash, a.password_hash, r.password_hash), r.granted_at,
                    t.sealed_seed, t.last_step, COALESCE(a.password_hash, r.password_hash), a.player_key
                FROM accounts a JOIN admin_roles r ON r.account_id = a.id LEFT JOIN admin_totp t ON t.account_id = a.id
                LEFT JOIN web_credentials w ON w.account_id = a.id LEFT JOIN staff_policy p ON p.account_id = a.id
                WHERE lower(a.name) = lower(?) AND (p.expires IS NULL OR p.expires = 0 OR p.expires > ?)
                """, row -> new StaffCredentialRow(row.getLong(1), row.getString(2), row.getString(3), row.getLong(4), row.getString(5),
                        row.getLong(6), row.getString(7), row.getString(8)), name, now);
    }

    /**
     * @return Whether anyone owns the network, for the first grant on the host.
     */

    public boolean hasOwner() {
        return sql.exists("SELECT account_id FROM admin_roles WHERE role_name = 'OWNER' LIMIT 1");
    }

    /**
     * @return How many owners cover every server and never expire.
     */

    public int countPermanentOwners() {
        return sql.queryOne("""
                SELECT count(*) FROM admin_roles r LEFT JOIN staff_policy p ON p.account_id = r.account_id
                WHERE r.role_name = 'OWNER' AND (p.account_id IS NULL OR (p.expires = 0 AND p.scopes = ''))
                """, row -> row.getInt(1));
    }

    /**
     * @param account The new operator.
     * @param role The role's name.
     * @param now When it was granted.
     */

    public void insert(long account, String role, long now) {
        sql.update("INSERT INTO admin_roles(account_id, role_name, granted_at) VALUES (?, ?, ?)", account, role, now);
    }

    /**
     * Changes a role. A password set on the host stays valid.
     * @param account The operator.
     * @param role The next role's name.
     * @param now When it was granted.
     */

    public void update(long account, String role, long now) {
        sql.update("UPDATE admin_roles SET role_name = ?, granted_at = ? WHERE account_id = ?", role, now, account);
    }

    /**
     * Ends every sign-in that has begun, since each remembers when the role was granted.
     * @param account The operator.
     * @param now The new time of the grant.
     */

    public void updateGranted(long account, long now) {
        sql.update("UPDATE admin_roles SET granted_at = ? WHERE account_id = ?", now, account);
    }

    /**
     * @param account The operator who loses its role.
     */

    public void delete(long account) {
        sql.update("DELETE FROM admin_roles WHERE account_id = ?", account);
    }
}
