package com.openrac.server.game.relay;

import com.openrac.common.net.limits.RateLimit;
import com.openrac.server.system.constants.RepeatConstants;

/**
 * How well one recipient's line carries what it gets. Acks that stay late tell that it fills up:
 * then it gets less, step by step, and after a while more again, one step at a time. Everybody's
 * movement goes over the same line, so all sources share it. Only used under the party's lock.
 */

public final class LineLoad {
    private final RateLimit late; // The bytes of late repeats it may still get.

    private long bestAnswer = Long.MAX_VALUE; // The least time an ack took, in nanoseconds.
    private long lateFrom; // The first of the late acks.
    private boolean isLate; // Whether the last ack was late.

    private int level; // Zero for a line that carries everything.
    private long changedAt; // When it got to that level.
    private long hold; // How long it stays there, zero before the first time.
    private boolean lowered; // Whether the last change gave the line more.

    /**
     * Starts with a line that carries everything.
     * @param late The bytes of late repeats the recipient may still get.
     */

    LineLoad(RateLimit late) {
        this.late = late;
    }

    /**
     * Notes how long an ack took.
     * @param took The time since its sample went out, in nanoseconds.
     * @param now The receive time in nanoseconds.
     */

    void note(long took, long now) {
        update(now);
        bestAnswer = Math.min(bestAnswer, took);

        // What was on the line already still comes late.
        if (level > 0 && now - changedAt < RepeatConstants.CROWDED_SETTLE_NANOS) return;

        boolean wasLate = isLate;

        isLate = took > bestAnswer + RepeatConstants.CROWDED_NANOS;

        // Only the first one tells since when.
        if (isLate && !wasLate) lateFrom = now;

        // A single late ack is only a spike.
        if (isLate && now - lateFrom >= RepeatConstants.CROWDED_LATE_NANOS) raise(now);
    }

    /**
     * Notes an ack of a sample that is gone. It can only tell that the way was long, never that it
     * was short.
     * @param took The time it took at least, in nanoseconds.
     * @param now The receive time in nanoseconds.
     */

    void noteAtLeast(long took, long now) {
        // Without a best answer nothing is late yet.
        if (bestAnswer == Long.MAX_VALUE || took <= bestAnswer + RepeatConstants.CROWDED_NANOS) return;

        note(took, now);
    }

    /**
     * Gives the line less.
     * @param now The time in nanoseconds.
     */

    private void raise(long now) {
        boolean soon = lowered && now - changedAt < RepeatConstants.CROWDED_CALM * hold;

        // Too much again so soon means that the wait was too short.
        if (soon) hold = Math.min(2 * hold, RepeatConstants.CROWDED_MOST_NANOS);
        // After a good while it is a new hitch.
        else if (level == 0) hold = RepeatConstants.CROWDED_FIRST_NANOS;

        // Still late with so little: maybe the way became longer.
        if (level > 0) bestAnswer = Long.MAX_VALUE;

        level = Math.min(level + 1, RepeatConstants.CROWDED_LEVELS);
        changedAt = now;
        lowered = false;
        isLate = false;
    }

    /**
     * Gives the line a step more once it had its time.
     * @param now The time in nanoseconds.
     */

    private void update(long now) {
        // The clock may start below zero, so only differences count.
        if (level == 0 || now - changedAt < hold) return;

        level--;
        changedAt = now;
        lowered = true;
        isLate = false;
    }

    /**
     * Pays for a repeat that is probably waste.
     * @param bytes Its size.
     * @param now The time in nanoseconds.
     * @return Whether the line has room for it.
     */

    boolean takeLate(int bytes, long now) {
        return !isCrowded(now) && late.take(bytes, now);
    }

    /**
     * @param now The time in nanoseconds.
     * @return Whether it should get only the samples it needs.
     */

    boolean isCrowded(long now) {
        update(now);

        return level > 0;
    }

    /**
     * @param now The time in nanoseconds.
     * @return Whether even that was too much, so that it gets whole packets once.
     */

    boolean isFull(long now) {
        update(now);

        return level == RepeatConstants.CROWDED_LEVELS;
    }
}
