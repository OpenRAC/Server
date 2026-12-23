package com.openrac.common.database.staff;

import com.openrac.common.database.Sql;

/**
 * The staff_policy table: which servers an operator covers, and until when. A role granted before the
 * table existed has no row and covers everything.
 */

public final class StaffPolicyDao {
    private final Sql sql;

    /**
     * @param sql The transaction, or the pool for reads.
     */

    public StaffPolicyDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param account An operator.
     * @return Its limits, or null without a row.
     */

    public StaffPolicyRow find(long account) {
        return sql.queryOne("SELECT scopes, expires FROM staff_policy WHERE account_id = ?",
                row -> new StaffPolicyRow(row.getString(1), row.getLong(2)), account);
    }

    /**
     * Looks up the role an account may use inside the game. A viewer has none, and neither has a role
     * from before appointments, which never reached the game.
     * @param account An account.
     * @param now The time to check expiry against.
     * @return The current appointment, or null.
     */

    public StaffAppointmentRow findAppointment(long account, long now) {
        return sql.queryOne("""
                SELECT r.role_name, p.scopes FROM staff_policy p JOIN admin_roles r ON r.account_id = p.account_id
                WHERE p.account_id = ? AND (p.expires = 0 OR p.expires > ?) AND r.role_name <> 'VIEWER'
                """, row -> new StaffAppointmentRow(row.getString(1), row.getString(2)), account, now);
    }

    /**
     * @param account An operator without a row.
     * @param policy Its limits.
     */

    public void insert(long account, StaffPolicyRow policy) {
        sql.update("INSERT INTO staff_policy VALUES (?, ?, ?)", account, policy.scopes(), policy.expires());
    }

    /**
     * @param account The operator whose limits go.
     */

    public void delete(long account) {
        sql.update("DELETE FROM staff_policy WHERE account_id = ?", account);
    }
}
