package com.openrac.server.game.party;

import com.openrac.server.system.constants.AdmissionConstants;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

/**
 * Bounds how often a player and an address may guess wrong at any password of this server, across
 * reconnects. A guess is reserved before the expensive check, so many at once cannot slip past the
 * limit, and a right one is given back. Its own monitor guards everything.
 */

final class GuessBudget {
    private final Map<String, Guesses> records = new HashMap<>();

    /**
     * Reserves a guess for a player and the address it comes from.
     * @param subject The player's subject.
     * @param address The player's address.
     * @param now The time, as Clock.now().
     * @return The guess to settle, or null when either has none left.
     */

    synchronized Guess reserve(String subject, String address, long now) {
        records.values().removeIf(guesses -> guesses.isSpent(now));

        // A full table refuses everybody rather than forget anybody.
        if (records.size() >= AdmissionConstants.MAX_FAILURE_RECORDS) return null;

        Guesses player = records.computeIfAbsent("key/" + subject, ignored -> new Guesses(AdmissionConstants.MAX_IDENTITY_FAILURES));
        Guesses network = records.computeIfAbsent("ip/" + address, ignored -> new Guesses(AdmissionConstants.MAX_ADDRESS_FAILURES));

        // Both have to have a guess left.
        if (player.isExhausted(now) || network.isExhausted(now)) return null;

        player.pending++;
        network.pending++;

        return new Guess(player, network);
    }

    /**
     * Gives a right guess back and counts a wrong one.
     * @param guess The guess that was reserved.
     * @param correct Whether it was right.
     * @param now The time, as Clock.now().
     */

    synchronized void settle(Guess guess, boolean correct, long now) {
        guess.player.settle(correct, now);
        guess.network.settle(correct, now);
    }

    /**
     * One guess, held against a player and an address until it is settled.
     * @param player The player's record.
     * @param network The address's record.
     */

    record Guess(Guesses player, Guesses network) {
    }

    /**
     * The recent wrong guesses of one player or address. A pending check holds a place, but only
     * confirmed failures start a lockout.
     */

    private static final class Guesses {
        private final int limit;
        private final ArrayDeque<Long> failures = new ArrayDeque<>(); // When each was made.
        private int pending;
        private long lockedUntil = Long.MIN_VALUE;

        /**
         * @param limit The wrong guesses allowed in one window.
         */

        private Guesses(int limit) {
            this.limit = limit;
        }

        /**
         * Forgets the failures the window has passed.
         * @param now The time, as Clock.now().
         */

        private void expire(long now) {
            failures.removeIf(time -> now - time >= AdmissionConstants.FAILURE_WINDOW_MILLIS);
        }

        /**
         * Releases a reserved guess, keeping a wrong one.
         * @param correct Whether it was right.
         * @param now The time, as Clock.now().
         */

        private void settle(boolean correct, long now) {
            pending--;

            // A right guess leaves no trace.
            if (correct) return;

            expire(now);
            failures.addLast(now);

            // The last one allowed locks the record for a whole window.
            if (failures.size() == limit) lockedUntil = now + AdmissionConstants.FAILURE_WINDOW_MILLIS;
        }

        /**
         * @param now The time, as Clock.now().
         * @return Whether nothing is left to remember.
         */

        private boolean isSpent(long now) {
            expire(now);

            return pending == 0 && failures.isEmpty() && now >= lockedUntil;
        }

        /**
         * @param now The time, as Clock.now().
         * @return Whether no guess is left for now.
         */

        private boolean isExhausted(long now) {
            return now < lockedUntil || pending + failures.size() >= limit;
        }
    }
}
