package com.openrac.server.game.moderation.evidence;

import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.server.system.constants.ModerationConstants;

import java.util.ArrayDeque;
import java.util.Base64;
import java.util.List;

/**
 * When a player moved in the last two minutes, as the server relayed it: a digest of the first
 * movement of each second. It backs or contradicts what others say they saw.
 */

public final class MovementTrace {
    private final ArrayDeque<Movement> movements = new ArrayDeque<>();

    /**
     * Notes a movement the server passed on.
     * @param generation The running match.
     * @param payload The relayed message.
     * @param now Elapsed milliseconds from Clock.now().
     */

    public synchronized void add(int generation, byte[] payload, long now) {
        Movement last = movements.peekLast();

        // One a second is enough to compare with.
        if (last != null && last.time() / 1000 == now / 1000 && last.generation() == generation) return;

        expire(now);

        // Two minutes of seconds always fit.
        if (movements.size() >= ModerationConstants.MAX_MOVEMENTS) movements.removeFirst();

        movements.add(new Movement(now, generation, digest(payload)));
    }

    /**
     * Forgets movements past the evidence window.
     * @param now Elapsed milliseconds from Clock.now().
     */

    public synchronized void expire(long now) {
        while (!movements.isEmpty() && now - movements.getFirst().time() >= ModerationConstants.EVIDENCE_WINDOW_MS) movements.removeFirst();
    }

    /**
     * Finds the movement a sample seen now belongs to.
     * @param generation The running match.
     * @param now Elapsed milliseconds from Clock.now().
     * @return The latest movement, or null when the player has not just moved.
     */

    public synchronized Movement findRecent(int generation, long now) {
        Movement last = movements.peekLast();

        return last != null && last.generation() == generation && now - last.time() <= ModerationConstants.SAMPLE_TOLERANCE_MS ? last : null;
    }

    /**
     * Lists the movements a report may cite.
     * @param generation The match it is about.
     * @param now Elapsed milliseconds from Clock.now().
     * @return The movements, oldest first.
     */

    public synchronized List<Movement> getMovements(int generation, long now) {
        return movements.stream()
                .filter(movement -> movement.generation() == generation && now - movement.time() <= ModerationConstants.TRACE_WINDOW_MS)
                .toList();
    }

    /**
     * @param generation The running match.
     * @param now Elapsed milliseconds from Clock.now().
     * @return Whether the server relayed a movement of the player in the last minute.
     */

    public synchronized boolean isActive(int generation, long now) {
        Movement last = movements.peekLast();

        return last != null && last.generation() == generation && now - last.time() <= ModerationConstants.WITNESS_WINDOW_MS;
    }

    /**
     * Shortens a message to something that only tells whether two are the same.
     * @param payload The message.
     * @return Its digest.
     */

    static String digest(byte[] payload) {
        return PlayerKeys.hash(Base64.getEncoder().encodeToString(payload)).substring(0, ModerationConstants.SAMPLE_DIGEST_LENGTH);
    }

    /**
     * The first relayed movement of a second.
     * @param time When, in elapsed milliseconds.
     * @param generation The match it was in.
     * @param digest A digest of the message.
     */

    public record Movement(long time, int generation, String digest) {}
}
