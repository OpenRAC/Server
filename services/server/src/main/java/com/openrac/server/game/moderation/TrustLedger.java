package com.openrac.server.game.moderation;

import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.server.database.moderation.ModerationState;
import com.openrac.server.database.moderation.ModerationStore;
import com.openrac.server.database.moderation.ReportCase;
import com.openrac.server.database.moderation.TrustRecord;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.hub.HubTrust;
import com.openrac.server.system.constants.ModerationConstants;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * What this server has seen of each verified key: games completed, reports and unreviewed
 * observations. It decides who may write free text, join trusted games and be matched with whom.
 */

public final class TrustLedger {
    private final ModerationStore store;

    // Queue observations so writing the policy never blocks the packet loop.
    private final Map<String, Long> flags = new ConcurrentHashMap<>();
    private final Queue<MatchCredit> credits = new ConcurrentLinkedQueue<>();

    /**
     * What a match changes in the records.
     * @param players Subject keys of the players who stayed to the end.
     * @param forfeits Subject keys of the hosts who threw it away.
     */

    private record MatchCredit(Set<String> players, Set<String> forfeits) { }

    /**
     * @param store Where the records are kept.
     */

    public TrustLedger(ModerationStore store) {
        this.store = store;
    }

    /**
     * Notes when a key was created or, for older certificates, first seen here.
     * @param playerKey The verified key.
     * @param created When it was created, in Unix seconds, 0 while unknown.
     */

    public void register(String playerKey, long created) {
        String subject = SubjectKeys.ofKey(playerKey);
        TrustRecord record = getRecord(subject);
        long now = System.currentTimeMillis() / 1000;
        // The verified date wins over the first sight.
        long start = created > 0 ? created : record.registered() > 0 ? record.registered() : now;

        // Every login of the day would otherwise write the file.
        if (record.registered() == start && record.ageDays() == TrustRecord.getAge(start)) return;

        store.commit(null, state -> state.getScores().compute(subject, (key, old) -> orEmpty(old).withRegistration(start)));
    }

    /**
     * Counts an unreviewed observation, which never changes a verdict.
     * @param playerKey The player's verified key, empty for a guest.
     */

    public void flag(String playerKey) {
        // Guests have no record to count in.
        if (PlayerKeys.isValid(playerKey)) flags.merge(SubjectKeys.ofKey(playerKey), 1L, Long::sum);
    }

    /**
     * Saves the queued observations and matches together, keeping them for a retry on disk errors.
     */

    public synchronized void flush() {
        // Most seconds have nothing to save.
        if (flags.isEmpty() && credits.isEmpty()) return;

        Map<String, Long> batch = Map.copyOf(flags);
        List<MatchCredit> matches = List.copyOf(credits);

        boolean saved = store.commit(null, state -> {
            batch.forEach((subject, count) -> state.getScores().compute(subject, (key, old) -> orEmpty(old).withFlags(count)));
            matches.forEach(match -> apply(state, match));
        });

        // The next second tries the whole batch again.
        if (!saved) return;

        // More may have arrived while the file was written.
        batch.forEach((subject, count) -> flags.computeIfPresent(subject, (key, total) -> total.equals(count) ? null : total - count));
        matches.forEach(match -> credits.poll());
    }

    /**
     * Credits one game per key regardless of split-screen seats. The room's lock is held here, and
     * its movement would wait for a file, so the next flush saves it.
     * @param players Subject keys of the verified players present from start to finish.
     * @param forfeits Subject keys of the hosts who forfeited in the final minute.
     */

    public void recordMatch(Set<String> players, Set<String> forfeits) {
        // A game of guests changes no record.
        if (players.isEmpty() && forfeits.isEmpty()) return;

        credits.add(new MatchCredit(Set.copyOf(players), Set.copyOf(forfeits)));
    }

    /**
     * Adds one match to the records of everyone it concerns.
     * @param state The snapshot being changed.
     * @param match The match.
     */

    private static void apply(ModerationState state, MatchCredit match) {
        Set<String> affected = new HashSet<>(match.players());
        affected.addAll(match.forfeits());

        for (String subject : affected)
            state.getScores().compute(subject, (key, old) -> orEmpty(old).withMatch(match.players().contains(subject), match.forfeits().contains(subject)));
    }

    /**
     * Applies a review to the reporter's record and, when accepted, to the reported player's.
     * @param state The snapshot being changed.
     * @param report The reviewed case.
     * @param accepted Whether the report was right.
     */

    void applyReview(ModerationState state, ReportCase report, boolean accepted) {
        state.getScores().compute(report.from(), (key, old) -> orEmpty(old).withOwnReport(accepted));

        // A dismissed report leaves the player's record alone.
        if (accepted) state.getScores().compute(report.to(), (key, old) -> orEmpty(old).withConfirmation());
    }

    /**
     * Tells whether Quick Match should pair a player with similar ones. Guest accounts have no key age.
     * @param player The player.
     * @param now The time in Unix seconds.
     * @return Whether its key is new or its trust low.
     */

    public boolean prefersSimilar(Session player, long now) {
        // Without a key there is no history to go by.
        if (player.getPlayerKey().isEmpty()) return false;

        TrustRecord record = getRecord(SubjectKeys.ofKey(player.getPlayerKey()));

        return record.registered() > 0 && now - record.registered() < ModerationConstants.NEW_KEY_SECONDS
                || record.getTrust().score() < ModerationConstants.REVIEWED_MIN_SCORE || HubTrust.isLowTrust(player.getAccountId());
    }

    /**
     * @param record A record, or null for a player never seen.
     * @return The record, or the empty one.
     */

    private static TrustRecord orEmpty(TrustRecord record) {
        return record == null ? TrustRecord.EMPTY : record;
    }

    /**
     * @param subject A subject key.
     * @return The player's record, empty for one never seen.
     */

    public TrustRecord getRecord(String subject) {
        return orEmpty(store.getState().getScores().get(subject));
    }

    /**
     * @param playerKey The verified key, empty for a guest.
     * @return Whether the player still needs to complete games to use free text.
     */

    public boolean isQuickOnly(String playerKey) {
        return !playerKey.isEmpty() && getRecord(SubjectKeys.ofKey(playerKey)).matches() < ModerationConstants.QUICK_CHAT_MATCHES;
    }

    /**
     * @param playerKey The verified key, empty for a guest.
     * @return Whether local reviews still allow the hub's trust decision.
     */

    public boolean isInGoodStanding(String playerKey) {
        return playerKey.isEmpty() || getRecord(SubjectKeys.ofKey(playerKey)).getTrust().score() >= ModerationConstants.REVIEWED_MIN_SCORE;
    }

    /**
     * @param playerKey The verified key, empty for a guest.
     * @return Whether the local history qualifies for trusted games.
     */

    public boolean isTrusted(String playerKey) {
        // Trust takes a key and some finished games.
        if (playerKey.isEmpty() || isQuickOnly(playerKey)) return false;

        int required = Math.max(ModerationConstants.REVIEWED_MIN_SCORE, ModerationConstants.TRUSTED_MIN_SCORE);

        return getRecord(SubjectKeys.ofKey(playerKey)).getTrust().score() >= required;
    }
}
