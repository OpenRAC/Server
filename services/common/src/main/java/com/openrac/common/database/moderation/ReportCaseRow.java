package com.openrac.common.database.moderation;

/**
 * A report a server's own moderators can review in the game.
 * @param number The short number the game shows.
 * @param report The report.
 * @param detail What only the game needs, as JSON.
 */

public record ReportCaseRow(int number, ReportRow report, String detail) {}
