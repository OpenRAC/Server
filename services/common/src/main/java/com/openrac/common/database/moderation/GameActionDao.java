package com.openrac.common.database.moderation;

import com.openrac.common.database.Sql;

/**
 * The game_actions table. It remembers the result of each moderation action a server sent, so a
 * repeated delivery is answered without acting twice.
 */

public final class GameActionDao {
    private final Sql sql;

    /**
     * @param sql The transaction, or the pool.
     */

    public GameActionDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param id A server registration and its action number.
     * @return How the action ended, or null when it is new.
     */

    public String findResult(String id) {
        return sql.queryOne("SELECT result FROM game_actions WHERE id = ?", row -> row.getString(1), id);
    }

    /**
     * @param id A server registration and its action number.
     * @param now When it was decided.
     * @param result How it ended.
     */

    public void insert(String id, long now, String result) {
        sql.update("INSERT INTO game_actions VALUES (?, ?, ?)", id, now, result);
    }

    /**
     * @param time Actions as old are forgotten.
     */

    public void deleteBefore(long time) {
        sql.update("DELETE FROM game_actions WHERE happened <= ?", time);
    }
}
