package com.openrac.common.database.moderation;

import com.openrac.common.database.Sql;
import com.openrac.common.database.accounts.AccountKeyRow;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What the regions enforce, read from the bans and mutes at once.
 */

public final class PolicyDao {
    private final Sql sql;

    /**
     * @param sql The transaction, or the pool.
     */

    public PolicyDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * Lists an account's restriction twice, by number and by key, since a region can check the key before it
     * knows the account.
     * @param now The time to check expiry against.
     * @return Every restriction that still counts.
     */

    public List<RestrictionRow> findRestrictions(long now) {
        List<RestrictionRow> restrictions = new ArrayList<>(sql.queryAll("""
                SELECT target || ':' || subject, expires, TRUE, FALSE, FALSE, server_scope, actor, reason FROM bans
                WHERE revoked IS NULL AND expires > ?
                """, PolicyDao::read, now));

        restrictions.addAll(sql.queryAll("""
                SELECT 'ACCOUNT:' || account_id, expires, FALSE, chat, voice, server_scope, actor, reason FROM mutes WHERE expires > ?
                """, PolicyDao::read, now));

        restrictions.addAll(sql.queryAll("""
                SELECT 'PLAYER_KEY:' || a.player_key, b.expires, TRUE, FALSE, FALSE, b.server_scope, b.actor, b.reason
                FROM bans b JOIN accounts a ON CAST(a.id AS VARCHAR) = b.subject
                WHERE b.target = 'ACCOUNT' AND a.player_key IS NOT NULL AND b.revoked IS NULL AND b.expires > ?
                """, PolicyDao::read, now));

        restrictions.addAll(sql.queryAll("""
                SELECT 'PLAYER_KEY:' || a.player_key, m.expires, FALSE, m.chat, m.voice, m.server_scope, m.actor, m.reason
                FROM mutes m JOIN accounts a ON a.id = m.account_id
                WHERE a.player_key IS NOT NULL AND m.expires > ?
                """, PolicyDao::read, now));

        return restrictions;
    }

    /**
     * @param playerKeys The public keys to look for.
     * @return The accounts that have one of them.
     */

    public List<AccountKeyRow> findAccounts(List<String> playerKeys) {
        // An empty list has no placeholders to fill.
        if (playerKeys.isEmpty()) return List.of();

        String placeholders = String.join(",", Collections.nCopies(playerKeys.size(), "?"));
        return sql.queryAll("SELECT player_key, id FROM accounts WHERE player_key IN (" + placeholders + ")",
                row -> new AccountKeyRow(row.getString(1), row.getLong(2)), playerKeys.toArray());
    }

    /**
     * Finds the website accounts whose number still matters: staff, and players with a sanction or a ranking.
     * A hub that keeps its accounts in memory must not give those numbers to anyone else.
     * @return The accounts, all without a key.
     */

    public List<Long> findRetained() {
        return sql.queryAll("""
                SELECT a.id FROM accounts a JOIN web_credentials w ON w.account_id = a.id
                WHERE a.player_key IS NULL AND (
                    EXISTS (SELECT 1 FROM admin_roles WHERE account_id = a.id)
                    OR EXISTS (SELECT 1 FROM server_roles WHERE account_id = a.id)
                    OR EXISTS (SELECT 1 FROM bans WHERE target = 'ACCOUNT' AND subject = CAST(a.id AS VARCHAR))
                    OR EXISTS (SELECT 1 FROM sanction_accounts WHERE account_id = a.id)
                    OR EXISTS (SELECT 1 FROM verified_rankings WHERE account_id = a.id))
                """, row -> row.getLong(1));
    }

    /**
     * @param row The result, at the row.
     * @return The restriction.
     */

    private static RestrictionRow read(ResultSet row) throws SQLException {
        return new RestrictionRow(row.getString(1), row.getLong(2), row.getBoolean(3), row.getBoolean(4), row.getBoolean(5), row.getString(6),
                row.getLong(7), row.getString(8));
    }
}
