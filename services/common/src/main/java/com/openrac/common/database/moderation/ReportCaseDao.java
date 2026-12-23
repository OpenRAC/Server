package com.openrac.common.database.moderation;

import com.openrac.common.database.Sql;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/**
 * The game_report_details table: the reports one server also shows inside the game.
 */

public final class ReportCaseDao {
    private static final String CASES = """
            SELECT p.*, d.case_number, d.detail FROM player_reports p
            JOIN game_report_details d ON d.report_id = p.id
            WHERE p.server_scope = ? AND p.issued > ?
            """;
    private static final String OPEN = """
            AND NOT EXISTS (SELECT 1 FROM admin_audit a WHERE a.target = p.id
                AND a.action IN ('REPORT_ACCEPT', 'REPORT_DISMISS') AND a.result = 'OK')
            """;

    private final Sql sql;

    /**
     * @param sql The transaction, or the pool for reads.
     */

    public ReportCaseDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param scope A server registration.
     * @param since Only cases issued later.
     * @return Its cases nobody has decided, oldest first.
     */

    public List<ReportCaseRow> findOpen(String scope, long since) {
        return sql.queryAll(CASES + OPEN + " ORDER BY d.case_number", ReportCaseDao::read, scope, since);
    }

    /**
     * @param scope A server registration.
     * @param since Only cases issued later.
     * @param number A case's number.
     * @return The case, or null once it is decided.
     */

    public ReportCaseRow findOpen(String scope, long since, int number) {
        return sql.queryOne(CASES + OPEN + " AND d.case_number = ?", ReportCaseDao::read, scope, since, number);
    }

    /**
     * @param scope A server registration.
     * @param since Only cases issued later.
     * @param report A report's number.
     * @return Its case on that server, decided or not, or null.
     */

    public ReportCaseRow findByReport(String scope, long since, String report) {
        return sql.queryOne(CASES + " AND p.id = ?", ReportCaseDao::read, scope, since, report);
    }

    /**
     * @param scope A server registration.
     * @param since Only cases issued later.
     * @param groupHash What a repeated report has in common.
     * @return Whether the group already has a case.
     */

    public boolean hasGroup(String scope, long since, String groupHash) {
        return sql.exists(CASES + " AND d.group_hash = ? LIMIT 1", scope, since, groupHash);
    }

    /**
     * @param scope A server registration.
     * @param since Only cases issued later.
     * @return How many cases wait there.
     */

    public int countOpen(String scope, long since) {
        return sql.queryOne("SELECT count(*) FROM (" + CASES + OPEN + ") cases", row -> row.getInt(1), scope, since);
    }

    /**
     * @param report The number of a stored report.
     * @param groupHash What a repeated report has in common.
     * @param detail What only the game needs, as JSON.
     */

    public void insert(String report, String groupHash, String detail) {
        sql.update("INSERT INTO game_report_details(report_id, group_hash, detail) VALUES (?, ?, ?)", report, groupHash, detail);
    }

    /**
     * @param row The result, at the row.
     * @return The case.
     */

    private static ReportCaseRow read(ResultSet row) throws SQLException {
        return new ReportCaseRow(row.getInt("case_number"), ReportDao.read(row), row.getString("detail"));
    }
}
