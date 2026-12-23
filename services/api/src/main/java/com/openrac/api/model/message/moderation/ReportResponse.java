package com.openrac.api.model.message.moderation;

import com.openrac.common.net.packets.model.moderation.ReportEvidence;

import java.util.List;

/**
 * One report of a player.
 * @param id Its number.
 * @param scope The server registration it came from.
 * @param reporter The reporter's account, zero for a guest.
 * @param subject The reported account, zero for a guest.
 * @param reporterSession The reporter's session on that server.
 * @param subjectSession The reported session on that server.
 * @param room The room both were in.
 * @param reason Why, in the reporter's words.
 * @param issuedAt When.
 * @param status PENDING, or what staff decided.
 * @param evidence The signed chat lines.
 */

public record ReportResponse(String id, String scope, long reporter, long subject, int reporterSession, int subjectSession, String room,
                             String reason, String issuedAt, String status, List<ReportEvidence> evidence) {}
