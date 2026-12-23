package com.openrac.common.model.fairplay;

/**
 * One registration's reviewed observations for an authenticated account.
 * Unreviewed reports cannot lower the score.
 */
public record Trust(long matches, long kicks, long flags, long confirmed, long upheld, long dismissed, long ageDays) {
    /** One unit of support at most, with a neutral prior of two correct and two incorrect reports. */
    public double accuracy() {
        return (upheld + 2.0) / (upheld + dismissed + 4.0);
    }

    /** A provisional score for reviews and opt-in trusted rooms. A kick or a cluster of anonymous claims cannot sink a key. */
    public int score() {
        long score = 50 + Math.min(10, ageDays) + Math.min(20, matches) - Math.min(5, kicks)
                - 10 * confirmed + Math.round(20 * (accuracy() - 0.5));
        return (int) Math.clamp(score, 0, 100);
    }
}
