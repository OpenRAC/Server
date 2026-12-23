package com.openrac.common.database.accounts;

import com.openrac.common.database.Sql;

/**
 * What keeps an account from being removed: an operator at work, or an active staff role. Its
 * statements only make sense inside the transaction that removes the account.
 */

public final class AccountGuardDao {
    private final Sql sql;

    /**
     * Creates the Dao.
     * @param sql The runner inside the transaction.
     */

    public AccountGuardDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * Locks the staff settings without waiting for an operator, who may be calling this hub.
     * @return Whether the lock was free.
     */

    public boolean lockStaffSettings() {
        return sql.exists("SELECT id FROM admin_settings WHERE id = 1 FOR UPDATE SKIP LOCKED");
    }

    /**
     * Locks an account until the transaction ends.
     * @param accountId The account.
     */

    public void lockAccount(long accountId) {
        sql.exists("SELECT id FROM accounts WHERE id = ? FOR UPDATE", accountId);
    }

    /**
     * @param accountId An account.
     * @return Whether it holds a staff role that has not expired.
     */

    public boolean hasActiveRole(long accountId) {
        return sql.exists("""
                SELECT r.account_id FROM admin_roles r LEFT JOIN staff_policy p ON p.account_id = r.account_id
                WHERE r.account_id = ? AND (p.expires IS NULL OR p.expires = 0 OR p.expires > ?)
                """, accountId, System.currentTimeMillis());
    }
}
