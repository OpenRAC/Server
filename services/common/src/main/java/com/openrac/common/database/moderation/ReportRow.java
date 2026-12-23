package com.openrac.common.database.moderation;

/**
 * One report of a player.
 * @param id Its public number.
 * @param scope The server registration it came from.
 * @param reporter The reporter's account, zero for a guest.
 * @param subject The reported account, zero for a guest.
 * @param reporterSession The reporter's session on that server.
 * @param subjectSession The reported session on that server.
 * @param room The room both were in.
 * @param reason Why, in the reporter's words.
 * @param issued When, in milliseconds since 1970.
 * @param evidence The signed chat lines, as JSON.
 * @param fingerprint What makes a repeated report the same one.
 */

public record ReportRow(String id, String scope, long reporter, long subject, int reporterSession, int subjectSession, String room,
                        String reason, long issued, String evidence, String fingerprint) {}
