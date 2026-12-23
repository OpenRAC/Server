package com.openrac.common.database.telemetry;

import com.openrac.common.database.Sql;
import com.openrac.common.model.fairplay.Trust;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The fair_matches table, and what it and the reviewed events say about an account on one server.
 */

public final class TrustDao {
    private final Sql sql;

    /**
     * @param sql The transaction, or the pool.
     */

    public TrustDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * Asks for every account at once, since a whole server's players are scored together.
     * @param registration A hub run and registration number.
     * @param accounts The accounts, also ones that no longer exist.
     * @param now The time their age is measured from.
     * @return What is known of each account.
     */

    public Map<Long, Trust> findAll(String registration, Collection<Long> accounts, long now) {
        String rows = String.join(",", Collections.nCopies(accounts.size(), "(CAST(? AS BIGINT))"));
        // Each of the six counts is limited to one registration.
        List<Object> values = new ArrayList<>(Collections.nCopies(6, registration));;
        values.addAll(accounts);

        Map<Long, Trust> trust = new HashMap<>();
        sql.queryAll("""
                SELECT p.id, a.created_at,
                    (SELECT COUNT(*) FROM fair_matches WHERE registration = ? AND account_id = p.id),
                    (SELECT COUNT(*) FROM telemetry_events WHERE registration = ? AND account_id = p.id AND event_type = 'ROOM' AND reason = 'KICK'),
                    (SELECT COUNT(*) FROM telemetry_events WHERE registration = ? AND account_id = p.id AND %s),
                    (SELECT COUNT(*) FROM telemetry_events WHERE registration = ? AND account_id = p.id AND verdict = 'CONFIRMED'),
                    (SELECT COUNT(*) FROM telemetry_events WHERE registration = ? AND reporter = p.id AND verdict = 'CONFIRMED'),
                    (SELECT COUNT(*) FROM telemetry_events WHERE registration = ? AND reporter = p.id AND verdict = 'FALSE')
                FROM (VALUES %s) AS p(id) LEFT JOIN accounts a ON a.id = p.id
                """.formatted(TelemetryEventDao.FLAG, rows), row -> trust.put(row.getLong(1), read(row, now)), values.toArray());
        return trust;
    }

    /**
     * @param registration A hub run and registration number.
     * @param account An account that finished a match there.
     * @param time When the match ended.
     */

    public void insertMatch(String registration, long account, long time) {
        sql.update("INSERT INTO fair_matches VALUES (?, ?, ?)", registration, account, time);
    }

    /**
     * @param time Matches from before are forgotten.
     */

    public void deleteBefore(long time) {
        sql.update("DELETE FROM fair_matches WHERE happened < ?", time);
    }

    /**
     * @param row The result, at the row.
     * @param now The time the account's age is measured from.
     * @return What is known of the account.
     */

    private static Trust read(ResultSet row, long now) throws SQLException {
        Timestamp created = row.getTimestamp(2);
        // An unknown reporter gets no credit for its age.
        long age = created == null ? 0 : Math.max(0, now - created.getTime()) / Duration.ofDays(1).toMillis();
        return new Trust(row.getLong(3), row.getLong(4), row.getLong(5), row.getLong(6), row.getLong(7), row.getLong(8), age);
    }
}
