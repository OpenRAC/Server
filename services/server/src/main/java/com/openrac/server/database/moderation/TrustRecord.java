package com.openrac.server.database.moderation;

import com.openrac.common.model.fairplay.Trust;

import java.util.concurrent.TimeUnit;

/**
 * Local match history and accepted or dismissed reports.
 * @param matches Games completed here.
 * @param losses Games forfeited as host in the final minute.
 * @param confirmed Reports against the player that were accepted.
 * @param upheld The player's own reports that were accepted.
 * @param dismissed The player's own reports that were dismissed.
 * @param registered When the key was created, in Unix seconds, 0 while unknown.
 * @param ageDays The key's age when the record was last written.
 * @param flags Unreviewed observations, which never change a verdict.
 */

public record TrustRecord(int matches, int losses, int confirmed, int upheld, int dismissed, long registered, long ageDays, long flags) {
    public static final TrustRecord EMPTY = new TrustRecord(0, 0, 0, 0, 0, 0, 0, 0);

    /**
     * @param completed Whether the player finished the game.
     * @param forfeited Whether the player ended it as host.
     * @return The record after that game.
     */

    public TrustRecord withMatch(boolean completed, boolean forfeited) {
        // A forfeit never counts as a finished game too.
        int finished = completed && !forfeited ? 1 : 0;

        return new TrustRecord(matches + finished, losses + (forfeited ? 1 : 0), confirmed, upheld, dismissed, registered, getAge(registered), flags);
    }

    /**
     * @param accepted Whether a report this player sent was accepted.
     * @return The record after that review.
     */

    public TrustRecord withOwnReport(boolean accepted) {
        return new TrustRecord(matches, losses, confirmed, upheld + (accepted ? 1 : 0), dismissed + (accepted ? 0 : 1), registered, getAge(registered), flags);
    }

    /**
     * @return The record after an accepted report against this player.
     */

    public TrustRecord withConfirmation() {
        return new TrustRecord(matches, losses, confirmed + 1, upheld, dismissed, registered, getAge(registered), flags);
    }

    /**
     * @param created When the key was created, in Unix seconds.
     * @return The record with that date.
     */

    public TrustRecord withRegistration(long created) {
        return new TrustRecord(matches, losses, confirmed, upheld, dismissed, created, getAge(created), flags);
    }

    /**
     * @param count New unreviewed observations.
     * @return The record with them added.
     */

    public TrustRecord withFlags(long count) {
        return new TrustRecord(matches, losses, confirmed, upheld, dismissed, registered, getAge(registered), flags + count);
    }

    /**
     * Works out a key's age.
     * @param registered When it was created, in Unix seconds, 0 while unknown.
     * @return The age in whole days.
     */

    public static long getAge(long registered) {
        // An unknown date must not look like a very old key.
        if (registered <= 0) return 0;

        long seconds = System.currentTimeMillis() / 1000 - registered;

        return Math.max(0, seconds) / TimeUnit.DAYS.toSeconds(1);
    }

    /**
     * @return The score reviews and opt-in rooms go by.
     */

    public Trust getTrust() {
        return new Trust(matches, losses, flags, confirmed, upheld, dismissed, getAge(registered));
    }
}
