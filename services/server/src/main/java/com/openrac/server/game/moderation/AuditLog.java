package com.openrac.server.game.moderation;

import com.openrac.server.database.moderation.AuditEntry;
import com.openrac.server.game.session.Session;

/**
 * Words this server's decisions the way its audit log keeps them.
 */

public final class AuditLog {
    private AuditLog() {}

    /**
     * Describes a decision made in the game.
     * @param actor The player who decided.
     * @param action What was done.
     * @param target Whom or what it was done to.
     * @param minutes How long it lasts, 0 for good.
     * @param reason Why.
     * @return The entry, timed now.
     */

    public static AuditEntry createEntry(Session actor, String action, String target, int minutes, String reason) {
        return new AuditEntry(System.currentTimeMillis(), SubjectKeys.ofPlayer(actor), actor.getName(), action, target, minutes, reason);
    }

    /**
     * @param accepted Whether a report was right.
     * @return The review in one word.
     */

    public static String describeReview(boolean accepted) {
        return accepted ? "Accepted" : "Dismissed";
    }
}
