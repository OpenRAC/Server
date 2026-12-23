package com.openrac.common.database.telemetry;

import com.openrac.common.database.Sql;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

/**
 * The telemetry_events table: what happened on the servers, never what was said.
 */

public final class TelemetryEventDao {
    // Earlier hubs also marked missing and tied replies as flags.
    static final String FLAG = "fair_source <> '' AND (event_type <> 'INTEGRITY' OR reason = 'MISMATCH')";
    private static final String INCIDENT = "(event_type IN ('REFUSAL', 'MOD_REFUSAL', 'SUSPICIOUS') OR (event_type = 'INTEGRITY' AND reason = 'MISMATCH'))";

    private final Sql sql;

    /**
     * @param sql The transaction, or the pool.
     */

    public TelemetryEventDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param server A server's registration number.
     * @param room A room's code there.
     * @param from The earliest time.
     * @param to The latest time.
     * @param limit The most rows.
     * @return What happened in the room, newest first.
     */

    public List<TelemetryEventRow> findByRoom(int server, String room, long from, long to, int limit) {
        return sql.queryAll("SELECT * FROM telemetry_events WHERE server_id = ? AND room = ? AND happened BETWEEN ? AND ? ORDER BY id DESC LIMIT ?",
                TelemetryEventDao::read, server, room, from, to, limit);
    }

    /**
     * @param account An account.
     * @param limit The most rows.
     * @return Its refusals, failed checks and repeated offences, newest first.
     */

    public List<TelemetryEventRow> findIncidents(long account, int limit) {
        return sql.queryAll("SELECT * FROM telemetry_events WHERE account_id = ? AND " + INCIDENT + " ORDER BY id DESC LIMIT ?",
                TelemetryEventDao::read, account, limit);
    }

    /**
     * @param type The event's name, empty for any.
     * @param since The earliest time.
     * @param limit The most rows.
     * @param offset How many rows to skip.
     * @return Everyone's refusals, failed checks and repeated offences, newest first.
     */

    public List<TelemetryEventRow> findIncidents(String type, long since, int limit, int offset) {
        return sql.queryAll("SELECT * FROM telemetry_events WHERE happened >= ? AND (? = '' OR event_type = ?) AND " + INCIDENT
                + " ORDER BY id DESC LIMIT ? OFFSET ?", TelemetryEventDao::read, since, type, type, limit, offset);
    }

    /**
     * @param source The check that raised the flag, empty for any.
     * @param server A server's registration number, zero for any.
     * @param since The earliest time.
     * @param limit The most rows.
     * @param offset How many rows to skip.
     * @return Fair play flags, newest first.
     */

    public List<TelemetryEventRow> findFlags(String source, long server, long since, int limit, int offset) {
        return sql.queryAll("SELECT * FROM telemetry_events WHERE " + FLAG + """
                 AND happened >= ? AND (? = '' OR fair_source = ?) AND (? = 0 OR server_id = ?) ORDER BY id DESC LIMIT ? OFFSET ?
                """, TelemetryEventDao::read, since, source, source, server, server, limit, offset);
    }

    /**
     * @param id A flag's number.
     * @return The flag, or null.
     */

    public TelemetryEventRow findFlag(long id) {
        return sql.queryOne("SELECT * FROM telemetry_events WHERE id = ? AND " + FLAG, TelemetryEventDao::read, id);
    }

    /**
     * Locks a player's claim, so two reviews cannot both decide it.
     * @param id The claim's number.
     * @return The claim, or null when the flag came from a server instead.
     */

    public TelemetryEventRow findClaim(long id) {
        return sql.queryOne("SELECT * FROM telemetry_events WHERE id = ? AND fair_source = 'PLAYER_CLAIM' FOR UPDATE", TelemetryEventDao::read, id);
    }

    /**
     * @param registration A hub run and registration number.
     * @param account An account.
     * @param since The earliest time.
     * @return How many of its messages the server refused.
     */

    public long countRefusals(String registration, long account, long since) {
        return sql.queryOne("""
                SELECT COALESCE(SUM(amount), 0) FROM telemetry_events WHERE registration = ? AND account_id = ? AND happened >= ? AND event_type = 'REFUSAL'
                """, row -> row.getLong(1), registration, account, since);
    }

    /**
     * @param since The earliest time.
     * @return How many refusals, crashes and failed checks there were on all servers.
     */

    public long countErrors(long since) {
        return sql.queryOne("""
                SELECT COALESCE(SUM(amount), 0) FROM telemetry_events WHERE happened >= ? AND
                (event_type IN ('REFUSAL', 'MOD_REFUSAL', 'CRASH') OR (event_type = 'INTEGRITY' AND reason = 'MISMATCH'))
                """, row -> row.getLong(1), since);
    }

    /**
     * @param event A new event.
     */

    public void insert(TelemetryEventRow event) {
        sql.update("""
                INSERT INTO telemetry_events(happened, server_id, room, account_id, session_id, event_type, reason, channel, amount, round_no,
                    registration, fair_source, fair_evidence, reporter, report_weight, verdict, result_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, event.time(), event.server(), event.room(), event.account(), event.session(), event.type(), event.reason(), event.channel(),
                event.count(), event.round(), event.registration(), event.source(), event.evidence(), event.reporter(), event.weight(),
                event.verdict(), event.result());
    }

    /**
     * @param id A claim's number.
     * @param verdict What staff decided.
     * @param reviewer The operator's account.
     */

    public void updateVerdict(long id, String verdict, long reviewer) {
        sql.update("UPDATE telemetry_events SET verdict = ?, reviewer = ? WHERE id = ?", verdict, reviewer, id);
    }

    /**
     * @param time Events from before are forgotten.
     */

    public void deleteBefore(long time) {
        sql.update("DELETE FROM telemetry_events WHERE happened < ?", time);
    }

    /**
     * @param row The result, at the row.
     * @return The event.
     */

    private static TelemetryEventRow read(ResultSet row) throws SQLException {
        return new TelemetryEventRow(row.getLong("id"), row.getLong("happened"), row.getInt("server_id"), row.getString("registration"),
                row.getString("room"), row.getLong("account_id"), row.getInt("session_id"), row.getString("event_type"), row.getString("reason"),
                row.getString("channel"), row.getLong("amount"), row.getInt("round_no"), row.getString("fair_source"),
                row.getString("fair_evidence"), row.getLong("reporter"), row.getDouble("report_weight"), row.getString("verdict"),
                row.getObject("result_id", UUID.class));
    }
}
