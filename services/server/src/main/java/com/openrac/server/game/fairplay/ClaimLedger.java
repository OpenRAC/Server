package com.openrac.server.game.fairplay;

import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.FairPlayConstants;

import java.util.HashMap;
import java.util.Map;

/**
 * Who reported whom in the last minute. One reporter raises one flag, and others only add weight
 * when they agree and the server saw the player move itself.
 */

final class ClaimLedger {
    private final Map<Vote, Claim> claims = new HashMap<>();
    private final Map<Integer, Long> corroborated = new HashMap<>(); // The last agreed flag, by target.

    /**
     * Notes a claim and decides whether it raises a flag.
     * @param sender The player reporting.
     * @param target The session id of the player reported.
     * @param mask The checks that failed.
     * @param moving Whether the server saw the target move in this game.
     * @param now Monotonic nanoseconds.
     * @return Whether to flag the player.
     */

    boolean add(Session sender, int target, int mask, boolean moving, long now) {
        claims.values().removeIf(claim -> now - claim.time() >= FairPlayConstants.CLAIM_WINDOW);

        Vote vote = new Vote(target, getReporter(sender));

        // Count one independent observation per identity.
        if (claims.putIfAbsent(vote, new Claim(now, mask)) != null) return false;
        // The first report of a player always counts.
        if (claims.keySet().stream().filter(other -> other.target() == target).count() <= 1) return true;
        // Corroboration requires server-observed movement.
        if (!isSupported(vote, mask) || !moving || isCorroborated(target, now)) return false;

        corroborated.put(target, now);

        return true;
    }

    /**
     * Forgets every claim before a new game.
     */

    void clear() {
        claims.clear();
        corroborated.clear();
    }

    /**
     * Looks for another reporter who saw the same. Different reasons cannot confirm each other.
     * @param vote The new vote.
     * @param mask Its checks.
     * @return Whether anyone else named one of the checks.
     */

    private boolean isSupported(Vote vote, int mask) {
        return claims.entrySet().stream()
                .anyMatch(entry -> entry.getKey().target() == vote.target() && !entry.getKey().equals(vote) && (entry.getValue().mask() & mask) != 0);
    }

    /**
     * @param target The session id of the player reported.
     * @param now Monotonic nanoseconds.
     * @return Whether agreeing reporters already flagged the player within a minute.
     */

    private boolean isCorroborated(int target, long now) {
        Long last = corroborated.get(target);

        return last != null && now - last < FairPlayConstants.CLAIM_WINDOW;
    }

    /**
     * Names a reporter by the strongest identity it has, so a new session is no new witness.
     * @param sender The player reporting.
     * @return The identity.
     */

    private static String getReporter(Session sender) {
        // A key is proven, an install id only claimed.
        if (!sender.getPlayerKey().isEmpty()) return "key:" + sender.getPlayerKey();
        // Any client can send an install id.
        if (!sender.getInstallId().isEmpty()) return "device:" + sender.getInstallId();

        return "session:" + sender.getId();
    }

    /** A reporter can vote once per target. */

    private record Vote(int target, String reporter) {}

    /** The time and reasons of a recent vote. */

    private record Claim(long time, int mask) {}
}
