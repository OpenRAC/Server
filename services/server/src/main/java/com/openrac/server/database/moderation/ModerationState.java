package com.openrac.server.database.moderation;

import com.openrac.server.game.moderation.SubjectKeys;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The complete policy snapshot saved by each commit. Its field names are the file's keys. Only the
 * copy a commit works on may be changed: the published one is read from every thread.
 */

public final class ModerationState {
    private int next = 1; // The next rule or case number.

    // Gson fills these from the file, so none is final.
    private Set<String> grants = new HashSet<>();
    private List<ModerationRule> rules = new ArrayList<>();
    private Map<String, TrustRecord> scores = new HashMap<>();
    private List<ReportCase> pending = new ArrayList<>();
    private Map<String, Long> groups = new HashMap<>();

    /**
     * Copies a snapshot, which a commit then changes.
     * @return The copy.
     */

    ModerationState copy() {
        ModerationState copy = new ModerationState();

        copy.next = next;
        copy.grants.addAll(grants);
        copy.rules.addAll(rules);
        copy.scores.putAll(scores);
        copy.pending.addAll(pending);
        copy.groups.putAll(groups);

        return copy;
    }

    /**
     * Drops what has expired, and rules on guests of an earlier run, whose sessions are gone.
     * @param now The time in UTC milliseconds.
     */

    void prune(long now) {
        rules.removeIf(rule -> !rule.isActive(now) || SubjectKeys.isStaleGuest(rule.subject()));
        groups.values().removeIf(until -> until <= now);
    }

    /**
     * @return A number no rule or case has had.
     */

    public int takeNumber() {
        return next++;
    }

    /**
     * @return The keys the owner made administrators.
     */

    public Set<String> getGrants() {
        return grants;
    }

    /**
     * @return Every sanction, expired ones included until the next commit.
     */

    public List<ModerationRule> getRules() {
        return rules;
    }

    /**
     * @return The players' records by subject key.
     */

    public Map<String, TrustRecord> getScores() {
        return scores;
    }

    /**
     * @return The cases waiting for a review.
     */

    public List<ReportCase> getPending() {
        return pending;
    }

    /**
     * @return Until when each group takes no further case, in UTC milliseconds.
     */

    public Map<String, Long> getGroups() {
        return groups;
    }
}
