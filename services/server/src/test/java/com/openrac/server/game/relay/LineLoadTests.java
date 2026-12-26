package com.openrac.server.game.relay;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.limits.RateLimit;
import com.openrac.server.system.constants.RepeatConstants;

/**
 * Checks when a line counts as full, how much less it gets and how it gets everything again.
 */

@DisplayName("Line Load Tests")
class LineLoadTests {
    private static final long MILLI = 1_000_000L;
    private static final long GOOD = 50 * MILLI; // What an ack takes on an empty line.
    private static final long LATE = GOOD + RepeatConstants.CROWDED_NANOS + MILLI;

    private final LineLoad line = new LineLoad(new RateLimit(1_000, 0));
    private long now = -5_000_000_000L; // The clock may start below zero.

    @BeforeEach
    void setUp() {
        line.note(GOOD, now);
    }

    @Nested
    @DisplayName("Full Line Tests")
    class FullTests {
        @Test
        @DisplayName("Late acks tell a full line only when they last")
        void testSpike() {
            answer(LATE, RepeatConstants.CROWDED_LATE_NANOS - 20 * MILLI);
            answer(GOOD, 20 * MILLI);
            answer(LATE, RepeatConstants.CROWDED_LATE_NANOS - 20 * MILLI);
            Assertions.assertFalse(line.isCrowded(now));

            answer(LATE, 40 * MILLI);
            Assertions.assertTrue(line.isCrowded(now));
            Assertions.assertFalse(line.isFull(now));
        }

        @Test
        @DisplayName("An ack of a sample that is gone can tell of a full line, but not of a good one")
        void testGone() {
            line.note(LATE, now);
            now += RepeatConstants.CROWDED_LATE_NANOS;
            line.noteAtLeast(GOOD, now);
            Assertions.assertFalse(line.isCrowded(now));

            line.noteAtLeast(LATE, now);
            Assertions.assertTrue(line.isCrowded(now));
        }

        @Test
        @DisplayName("Acks that stay late take the second step, and it goes back one step at a time")
        void testSteps() {
            crowd();
            answer(LATE, RepeatConstants.CROWDED_SETTLE_NANOS + RepeatConstants.CROWDED_LATE_NANOS + 40 * MILLI);
            Assertions.assertTrue(line.isFull(now));

            answer(GOOD, RepeatConstants.CROWDED_FIRST_NANOS);
            Assertions.assertFalse(line.isFull(now));
            Assertions.assertTrue(line.isCrowded(now));

            answer(GOOD, RepeatConstants.CROWDED_FIRST_NANOS);
            Assertions.assertFalse(line.isCrowded(now));
        }

        @Test
        @DisplayName("Late repeats draw from one budget and stop on a crowded line")
        void testLate() {
            Assertions.assertTrue(line.takeLate(600, now));
            Assertions.assertFalse(line.takeLate(600, now));
            Assertions.assertTrue(line.takeLate(300, now));

            crowd();
            Assertions.assertFalse(line.takeLate(10, now));
        }
    }

    @Nested
    @DisplayName("Recovery Tests")
    class RecoveryTests {
        @Test
        @DisplayName("After a hitch a line gets everything again in ten seconds")
        void testHitch() {
            crowd();
            // Late ones that were on their way change nothing.
            answer(LATE, RepeatConstants.CROWDED_SETTLE_NANOS - 20 * MILLI);
            answer(GOOD, 500 * MILLI);
            Assertions.assertFalse(line.isFull(now));

            answer(GOOD, RepeatConstants.CROWDED_FIRST_NANOS);
            Assertions.assertFalse(line.isCrowded(now));
        }

        @Test
        @DisplayName("A line that fills up again soon waits twice as long, up to a limit")
        void testAgain() {
            long wait = RepeatConstants.CROWDED_FIRST_NANOS;

            for (int i = 0; i < 6; i++) {
                crowd();

                long left = wait - 100 * MILLI;

                Assertions.assertTrue(line.isCrowded(now + left), "round " + i);
                now += wait;
                Assertions.assertFalse(line.isCrowded(now), "round " + i);
                wait = Math.min(2 * wait, RepeatConstants.CROWDED_MOST_NANOS);
            }

            // Much later it is a new hitch.
            answer(GOOD, RepeatConstants.CROWDED_CALM * RepeatConstants.CROWDED_MOST_NANOS);
            crowd();
            Assertions.assertFalse(line.isCrowded(now + RepeatConstants.CROWDED_FIRST_NANOS));
        }

        @Test
        @DisplayName("A line that became longer for good gets everything again")
        void testLonger() {
            for (int i = 0; i < 4 * RepeatConstants.CROWDED_FIRST_NANOS / (20 * MILLI); i++) answer(LATE, 20 * MILLI);

            Assertions.assertFalse(line.isCrowded(now));
        }
    }

    /**
     * Fills the line up just long enough to be noticed.
     */

    private void crowd() {
        answer(GOOD, 20 * MILLI);
        answer(LATE, RepeatConstants.CROWDED_LATE_NANOS + 20 * MILLI);
        Assertions.assertTrue(line.isCrowded(now));
    }

    /**
     * Answers fifty times a second.
     * @param took What each ack takes.
     * @param length For how long.
     */

    private void answer(long took, long length) {
        for (long end = now + length; now < end; now += 20 * MILLI) line.note(took, now);
    }
}
