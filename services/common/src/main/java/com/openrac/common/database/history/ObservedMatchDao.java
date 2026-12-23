package com.openrac.common.database.history;

import com.openrac.common.database.Sql;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/**
 * The match_history table: matches the API saw end.
 */

public final class ObservedMatchDao {
    private final Sql sql;

    /**
     * @param sql The transaction, or the pool.
     */

    public ObservedMatchDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * Matches players by text, so a caller still checks who took part.
     * @param filter Which matches to find.
     * @param limit The most rows.
     * @return Matches, newest first.
     */

    public List<ObservedMatchRow> findAll(MatchFilter filter, int limit) {
        return sql.queryAll("""
                SELECT * FROM match_history WHERE (? = 0 OR id = ?) AND (? = '' OR family = ?) AND (? = -1 OR map = ?) AND (? = -1 OR mode = ?)
                AND ended >= ? AND ended < ? AND (? = 0 OR position(? IN participants) > 0) ORDER BY ended DESC LIMIT ?
                """, ObservedMatchDao::read, filter.id(), filter.id(), filter.family(), filter.family(), filter.map(), filter.map(),
                filter.mode(), filter.mode(), filter.from(), filter.to(), filter.account(), "\"account\":" + filter.account(), limit);
    }

    /**
     * @param match A match that just ended.
     */

    public void insert(ObservedMatchRow match) {
        sql.update("""
                INSERT INTO match_history(server_id, server_name, region, room, family, map, mode, started, ended, participants)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, match.server(), match.serverName(), match.region(), match.room(), match.family(), match.map(), match.mode(),
                match.started(), match.ended(), match.participants());
    }

    /**
     * @param row The result, at the row.
     * @return The match.
     */

    private static ObservedMatchRow read(ResultSet row) throws SQLException {
        return new ObservedMatchRow(row.getLong("id"), row.getInt("server_id"), row.getString("server_name"), row.getString("region"),
                row.getString("room"), row.getString("family"), row.getInt("map"), row.getInt("mode"), row.getLong("started"),
                row.getLong("ended"), row.getString("participants"));
    }
}
