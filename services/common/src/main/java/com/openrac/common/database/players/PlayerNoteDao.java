package com.openrac.common.database.players;

import com.openrac.common.database.Sql;

import java.util.List;

/**
 * The player_notes table.
 */

public final class PlayerNoteDao {
    private final Sql sql;

    /**
     * @param sql The transaction, or the pool.
     */

    public PlayerNoteDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param row A new note.
     */

    public void insert(PlayerNoteRow row) {
        sql.update("INSERT INTO player_notes(account_id, actor, issued, note) VALUES (?, ?, ?, ?)", row.account(), row.actor(), row.issued(), row.note());
    }

    /**
     * @param account The player.
     * @param limit The most rows.
     * @return Notes about the player, newest first.
     */

    public List<PlayerNoteRow> findByAccount(long account, int limit) {
        return sql.queryAll("SELECT account_id, actor, issued, note FROM player_notes WHERE account_id = ? ORDER BY id DESC LIMIT ?",
                row -> new PlayerNoteRow(row.getLong(1), row.getLong(2), row.getLong(3), row.getString(4)), account, limit);
    }
}
