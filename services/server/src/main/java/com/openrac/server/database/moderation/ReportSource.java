package com.openrac.server.database.moderation;

import com.openrac.server.system.constants.ModerationConstants;

/**
 * Which players and match a report is about, in session ids.
 * @param observer The session that reported.
 * @param subject The session reported.
 * @param generation The match its samples come from, 0 without samples.
 * @param slot The game slot they show, NO_SLOT without samples.
 */

public record ReportSource(int observer, int subject, int generation, int slot) {
    /**
     * Describes a report without samples of a match.
     * @param observer The session that reported.
     * @param subject The session reported.
     * @return The source.
     */

    public static ReportSource withoutSamples(int observer, int subject) {
        return new ReportSource(observer, subject, 0, ModerationConstants.NO_SLOT);
    }
}
