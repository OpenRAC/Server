package com.openrac.common.database.players;

import com.openrac.common.database.Sql;

import java.util.List;

/**
 * The player_activity table: which days each account played, and with what.
 */

public final class PlayerActivityDao {
    private final Sql sql;

    /**
     * @param sql The transaction, or the pool.
     */

    public PlayerActivityDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param account An account.
     * @param limit The most rows.
     * @return How it played, most recent first.
     */

    public List<PlayerActivityRow> findByAccount(long account, int limit) {
        return sql.queryAll("""
                SELECT account_id, day_start, disc, version, mods, first_seen, last_seen FROM player_activity
                WHERE account_id = ? ORDER BY last_seen DESC LIMIT ?
                """, row -> new PlayerActivityRow(row.getLong(1), row.getLong(2), row.getString(3), row.getString(4), row.getString(5),
                        row.getLong(6), row.getLong(7)), account, limit);
    }

    /**
     * @param activity An account, day, disc, version and mod set.
     * @return When it was last seen like this, or null for the first time.
     */

    public Long findLastSeen(PlayerActivityRow activity) {
        return sql.queryOne("SELECT last_seen FROM player_activity WHERE account_id = ? AND day_start = ? AND disc = ? AND version = ? AND mods = ?",
                row -> row.getLong(1), activity.account(), activity.day(), activity.disc(), activity.version(), activity.modSet());
    }

    /**
     * @param account An account.
     * @return The start of the last day it played, or -1 when it never has.
     */

    public long findLastDay(long account) {
        return sql.queryOne("SELECT COALESCE(MAX(day_start), -1) FROM player_activity WHERE account_id = ?", row -> row.getLong(1), account);
    }

    /**
     * @param activity A new way to play on a day.
     */

    public void insert(PlayerActivityRow activity) {
        sql.update("INSERT INTO player_activity VALUES (?, ?, ?, ?, ?, ?, ?)", activity.account(), activity.day(), activity.disc(),
                activity.version(), activity.modSet(), activity.firstSeen(), activity.lastSeen());
    }

    /**
     * @param activity A stored activity with a later last time.
     */

    public void updateLastSeen(PlayerActivityRow activity) {
        sql.update("UPDATE player_activity SET last_seen = ? WHERE account_id = ? AND day_start = ? AND disc = ? AND version = ? AND mods = ?",
                activity.lastSeen(), activity.account(), activity.day(), activity.disc(), activity.version(), activity.modSet());
    }

    /**
     * @param time Activity that ended before is forgotten.
     */

    public void deleteBefore(long time) {
        sql.update("DELETE FROM player_activity WHERE last_seen < ?", time);
    }
}
