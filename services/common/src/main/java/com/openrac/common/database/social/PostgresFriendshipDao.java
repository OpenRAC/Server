package com.openrac.common.database.social;

import com.openrac.common.database.Sql;

import java.util.List;

/**
 * Old friendships in PostgreSQL. A hub without a database never had any.
 */

public final class PostgresFriendshipDao implements FriendshipDao {
    private final Sql sql;

    /**
     * Creates the Dao.
     * @param sql The runner on the pool.
     */

    public PostgresFriendshipDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @return Confirmed pairs whose accounts both hold a key, in order.
     */

    @Override
    public List<FriendshipRow> findBound() {
        return sql.queryAll("""
                SELECT f.first_id, f.second_id FROM legacy_friendships f
                JOIN accounts a ON a.id = f.first_id AND a.player_key IS NOT NULL
                JOIN accounts b ON b.id = f.second_id AND b.player_key IS NOT NULL
                ORDER BY f.first_id, f.second_id
                """, row -> new FriendshipRow(row.getLong(1), row.getLong(2)));
    }
}
