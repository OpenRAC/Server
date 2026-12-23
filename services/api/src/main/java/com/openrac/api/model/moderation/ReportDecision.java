package com.openrac.api.model.moderation;

import com.openrac.api.net.http.ApiException;

/**
 * What became of a player's report. The audit entry is the only record of it.
 */

public enum ReportDecision {
    ACCEPT("accept"), DISMISS("dismiss");

    private static final String ACTION_PREFIX = "REPORT_";

    private final String wireName;

    /**
     * @param wireName The decision as requests spell it.
     */

    ReportDecision(String wireName) {
        this.wireName = wireName;
    }

    /**
     * @param name A decision as requests spell it.
     * @return The decision.
     */

    public static ReportDecision parse(String name) {
        for (ReportDecision decision : values()) if (decision.wireName.equals(name)) return decision;

        throw ApiException.invalid();
    }

    /**
     * @param accepted Whether the reviewer agreed with the report.
     * @return The decision.
     */

    public static ReportDecision of(boolean accepted) {
        return accepted ? ACCEPT : DISMISS;
    }

    /**
     * @return The audit action that records it.
     */

    public String getAction() {
        return ACTION_PREFIX + name();
    }
}
