package com.openrac.common.database.moderation;

/**
 * A report with what staff decided.
 * @param report The report.
 * @param decision The audit's action, or null while it waits.
 */

public record ReviewedReportRow(ReportRow report, String decision) {}
