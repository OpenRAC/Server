package com.openrac.server.game.moderation;

import com.openrac.server.database.moderation.AuditEntry;
import com.openrac.server.database.moderation.ReportCase;
import com.openrac.server.game.session.Session;

import java.util.List;

/**
 * The cases waiting for a review: this server's own file, or the database it shares with the API
 * when both run in one process.
 */

interface ReportQueue {
    /**
     * Queues a case, one per group and day.
     * @param report The case.
     * @param reporter The reporter's account, 0 for a guest or the server.
     * @param player The reported player.
     * @return Whether it was taken.
     */

    boolean submit(ReportCase report, long reporter, Session player);

    /**
     * Decides a case. Nobody reviews a report they sent or are the subject of.
     * @param audit The decision.
     * @param account The reviewer's account, 0 for none.
     * @param id The case's number.
     * @param accepted Whether the report was right.
     * @return Whether the decision was saved.
     */

    boolean review(AuditEntry audit, long account, int id, boolean accepted);

    /**
     * @return The cases waiting, oldest first.
     */

    List<ReportCase> getPending();
}
