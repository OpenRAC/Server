package com.openrac.common.database.moderation;

import com.openrac.common.database.Sql;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/**
 * The mutes table.
 */

public final class MuteDao {
    private final Sql sql;

    /**
     * @param sql The transaction, or the pool for reads.
     */

    public MuteDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param account A player.
     * @param limit The most rows.
     * @return The player's mutes, newest first.
     */

    public List<MuteRow> findByAccount(long account, int limit) {
        return sql.queryAll("SELECT * FROM mutes WHERE account_id = ? ORDER BY issued DESC LIMIT ?", MuteDao::read, account, limit);
    }

    /**
     * @param mute A new mute.
     */

    public void insert(MuteRow mute) {
        sql.update("INSERT INTO mutes(id, account_id, chat, voice, reason, actor, issued, expires, server_scope) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                mute.id(), mute.account(), mute.chat(), mute.voice(), mute.reason(), mute.actor(), mute.issued(), mute.expires(), mute.scope());
    }

    /**
     * Ends a mute early. One that already ended keeps its date.
     * @param id Its number.
     * @param now When it ends.
     */

    public void end(String id, long now) {
        sql.update("UPDATE mutes SET expires = ? WHERE id = ? AND expires > ?", now, id, now);
    }

    /**
     * @param row The result, at the row.
     * @return The mute.
     */

    private static MuteRow read(ResultSet row) throws SQLException {
        return new MuteRow(row.getString("id"), row.getLong("account_id"), row.getBoolean("chat"), row.getBoolean("voice"), row.getString("reason"),
                row.getLong("actor"), row.getLong("issued"), row.getLong("expires"), row.getString("server_scope"));
    }
}
