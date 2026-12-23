package com.openrac.common.database.moderation;

import com.openrac.common.database.Sql;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/**
 * The bans table, and the players a ban of a device or network was aimed at.
 */

public final class BanDao {
    private final Sql sql;

    /**
     * @param sql The transaction, or the pool for reads.
     */

    public BanDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param id A ban's number.
     * @return The ban, or null.
     */

    public BanRow find(String id) {
        return sql.queryOne("SELECT * FROM bans WHERE id = ?", BanDao::read, id);
    }

    /**
     * @param limit The most rows.
     * @param offset How many rows to skip.
     * @return Every ban, newest first.
     */

    public List<BanRow> findAll(int limit, int offset) {
        return sql.queryAll("SELECT * FROM bans ORDER BY issued DESC, id LIMIT ? OFFSET ?", BanDao::read, limit, offset);
    }

    /**
     * @param account An account.
     * @param playerKey Its public key, empty without one.
     * @param limit The most rows.
     * @return The bans that name either, newest first.
     */

    public List<BanRow> findByPlayer(long account, String playerKey, int limit) {
        return sql.queryAll("""
                SELECT * FROM bans WHERE (target = 'ACCOUNT' AND subject = ?) OR (target = 'PLAYER_KEY' AND subject = ?)
                ORDER BY issued DESC LIMIT ?
                """, BanDao::read, Long.toString(account), playerKey, limit);
    }

    /**
     * @param ban A new ban.
     */

    public void insert(BanRow ban) {
        sql.update("INSERT INTO bans(id, target, subject, reason, actor, issued, expires, server_scope) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                ban.id(), ban.target(), ban.subject(), ban.reason(), ban.actor(), ban.issued(), ban.expires(), ban.scope());
    }

    /**
     * Lets a player appeal a ban that names only a device or a network.
     * @param id The ban's number.
     * @param account The player it was aimed at.
     */

    public void insertOwner(String id, long account) {
        sql.update("INSERT INTO sanction_accounts VALUES (?, ?)", id, account);
    }

    /**
     * Lifts a ban that still stands.
     * @param id Its number.
     * @param now When it was lifted.
     */

    public void revoke(String id, long now) {
        sql.update("UPDATE bans SET revoked = ? WHERE id = ? AND revoked IS NULL", now, id);
    }

    /**
     * @param row The result, at the row.
     * @return The ban.
     */

    private static BanRow read(ResultSet row) throws SQLException {
        // A ban still standing has no lifting time.
        Long revoked = row.getObject("revoked") == null ? null : row.getLong("revoked");
        return new BanRow(row.getString("id"), row.getString("target"), row.getString("subject"), row.getString("reason"), row.getLong("actor"),
                row.getLong("issued"), row.getLong("expires"), revoked, row.getString("server_scope"));
    }
}
