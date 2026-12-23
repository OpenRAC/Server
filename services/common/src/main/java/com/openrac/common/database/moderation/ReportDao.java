package com.openrac.common.database.moderation;

import com.openrac.common.database.Sql;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The player_reports table. A decision lives in the audit, which outlasts the evidence.
 */

public final class ReportDao {
    private static final String REVIEWED = """
            SELECT p.*, a.action AS decision FROM player_reports p LEFT JOIN admin_audit a
            ON a.target = p.id AND a.action IN ('REPORT_ACCEPT', 'REPORT_DISMISS') AND a.result = 'OK'
            WHERE p.issued > ?
            """;

    private final Sql sql;

    /**
     * @param sql The transaction, or the pool for reads.
     */

    public ReportDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param scopes The server registrations to match, empty for every one.
     * @param since Only reports issued later.
     * @param limit The most rows.
     * @param offset How many rows to skip.
     * @return Reports, the waiting ones first, then newest first.
     */

    public List<ReviewedReportRow> findAll(List<String> scopes, long since, int limit, int offset) {
        // Every scope is a bound value, never part of the statement.
        String filter = scopes.isEmpty() ? "" : " AND p.server_scope IN (" + String.join(",", Collections.nCopies(scopes.size(), "?")) + ")";
        List<Object> values = new ArrayList<>();
        values.add(since);
        values.addAll(scopes);
        values.add(limit);
        values.add(offset);

        String order = " ORDER BY CASE WHEN a.action IS NULL THEN 0 ELSE 1 END, p.issued DESC, p.id LIMIT ? OFFSET ?";
        return sql.queryAll(REVIEWED + filter + order, ReportDao::readReviewed, values.toArray());
    }

    /**
     * @param id A report's number.
     * @param since Only reports issued later.
     * @return The report, or null.
     */

    public ReviewedReportRow find(String id, long since) {
        return sql.queryOne(REVIEWED + " AND p.id = ?", ReportDao::readReviewed, since, id);
    }

    /**
     * @param fingerprint What makes a repeated report the same one.
     * @return Whether it was filed before.
     */

    public boolean hasFingerprint(String fingerprint) {
        return sql.exists("SELECT id FROM player_reports WHERE fingerprint = ?", fingerprint);
    }

    /**
     * @param report A new report.
     */

    public void insert(ReportRow report) {
        sql.update("INSERT INTO player_reports VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", report.id(), report.scope(), report.reporter(),
                report.subject(), report.reporterSession(), report.subjectSession(), report.room(), report.reason(), report.issued(),
                report.evidence(), report.fingerprint());
    }

    /**
     * @param time Reports as old are forgotten.
     */

    public void deleteBefore(long time) {
        sql.update("DELETE FROM player_reports WHERE issued <= ?", time);
    }

    /**
     * @param row A result with the columns of player_reports, at the row.
     * @return The report.
     */

    static ReportRow read(ResultSet row) throws SQLException {
        return new ReportRow(row.getString("id"), row.getString("server_scope"), row.getLong("reporter"), row.getLong("subject"),
                row.getInt("reporter_session"), row.getInt("subject_session"), row.getString("room"), row.getString("reason"),
                row.getLong("issued"), row.getString("evidence"), row.getString("fingerprint"));
    }

    /**
     * @param row The result, at the row.
     * @return The report with its decision.
     */

    private static ReviewedReportRow readReviewed(ResultSet row) throws SQLException {
        return new ReviewedReportRow(read(row), row.getString("decision"));
    }
}
