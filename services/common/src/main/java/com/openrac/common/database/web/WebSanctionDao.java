package com.openrac.common.database.web;

import com.openrac.common.database.Sql;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;

/**
 * A player's own bans, mutes and appeals.
 */

public final class WebSanctionDao {
    private final Sql sql;

    /**
     * @param sql The runner on the pool or inside a transaction.
     */

    public WebSanctionDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * Matches exact ownership, which leaves out unrelated players behind a shared address.
     * @param accountId The account.
     * @param playerKey Its launcher key, or empty.
     * @return Its sanctions, newest first.
     */

    public List<WebSanctionRow> findByAccount(long accountId, String playerKey) {
        return sql.queryAll("""
                SELECT s.*, a.id AS appeal_id, a.message, a.issued AS filed, a.decision FROM (
                    SELECT id, 'ban' AS kind, server_scope, reason, issued, expires, revoked, false AS chat, false AS voice
                    FROM bans WHERE (target = 'ACCOUNT' AND subject = ?) OR (target = 'PLAYER_KEY' AND subject = ? AND subject <> '')
                        OR id IN (SELECT ban_id FROM sanction_accounts WHERE account_id = ?)
                    UNION ALL
                    SELECT id, 'mute', server_scope, reason, issued, expires, NULL, chat, voice FROM mutes WHERE account_id = ?
                ) s LEFT JOIN player_appeals a ON a.ban_id = s.id ORDER BY s.issued DESC, s.id
                """, row -> read(row, accountId), Long.toString(accountId), playerKey, accountId, accountId);
    }

    /**
     * Stores an undecided appeal. The unique sanction id refuses a second one.
     * @param appeal The appeal.
     */

    public void insertAppeal(WebAppealRow appeal) {
        sql.update("INSERT INTO player_appeals (id, ban_id, actor, issued, message) VALUES (?, ?, ?, ?, ?)",
                appeal.id(), appeal.sanctionId(), appeal.accountId(), appeal.issued(), appeal.message());
    }

    /**
     * @param row A result at a sanction.
     * @param accountId The account it belongs to.
     * @return The sanction and its appeal.
     * @throws SQLException When a column cannot be read.
     */

    private WebSanctionRow read(ResultSet row, long accountId) throws SQLException {
        String id = row.getString("id");
        String appealId = row.getString("appeal_id");

        // Most sanctions are never appealed.
        WebAppealRow appeal = appealId == null ? null : new WebAppealRow(appealId, id, accountId, row.getLong("filed"), row.getString("message"),
                Objects.toString(row.getString("decision"), ""));

        return new WebSanctionRow(id, row.getString("kind"), row.getString("server_scope"), row.getString("reason"), row.getLong("issued"),
                row.getLong("expires"), row.getObject("revoked") != null, row.getBoolean("chat"), row.getBoolean("voice"), appeal);
    }
}
