package com.openrac.server.fairplay;

import com.openrac.fairplay.Evidence;
import com.openrac.fairplay.Trust;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

class TrafficGapsTests {
    private static final long SECOND = 1_000_000_000L;

    @Test
    void networkSilenceIsNotIdleAndASeatIsIndependent() {
        TrafficGaps gaps = new TrafficGaps();
        for (int second = 0; second <= 125; second++) {
            // Cross nanoTime's signed wrap.
            long now = Long.MAX_VALUE - 30 * SECOND + second * SECOND;
            Assertions.assertEquals(0, gaps.movement(9, now));
            if (second % 5 == 0) {
                Assertions.assertEquals(second == 120 ? 120000 : 0, gaps.activity(9, 1, false, now));
                Assertions.assertEquals(0, gaps.activity(9, 2, second == 30, now));
                Assertions.assertEquals(0, gaps.activity(8, 3, false, now));
            }
        }
        TrafficGaps silent = new TrafficGaps();
        for (int second = 0; second <= 240; second++) {
            if (second > 40 && second < 160) continue;
            long now = second * SECOND;
            Assertions.assertEquals(second == 160 ? 120000 : 0, silent.movement(1, now));
            if (second % 5 == 0) Assertions.assertEquals(0, silent.activity(1, 2, false, now));
        }
    }

    @Test
    void delayedAndLostPacketsOrMissingInputSummariesDoNotTrigger() {
        TrafficGaps traffic = new TrafficGaps();
        for (int tick = 0; tick < 600; tick++) {
            long now = tick * SECOND / 2;
            if (tick % 3 == 0) Assertions.assertEquals(0, traffic.movement(7, now));
            if (tick % 10 == 0 && tick % 80 != 0) Assertions.assertEquals(0, traffic.activity(7, 0, false, now));
        }
        Assertions.assertEquals(4000, traffic.movement(7, 302 * SECOND + SECOND / 2));
        Assertions.assertEquals(0, traffic.movement(7, 306 * SECOND));
    }

    @Test
    void boundedRowsInDescendingAgeWithAnExactTrigger() {
        byte[] bytes = new byte[61 * 20];
        ByteBuffer wire = ByteBuffer.wrap(bytes);
        for (int i = 0; i < 61; i++) wire.putShort(i * 20, (short) (60000 - 1000 * i));
        bytes[bytes.length - 7] = 12;
        Assertions.assertTrue(Evidence.valid(12, bytes));
        Assertions.assertFalse(Evidence.valid(4, bytes));
        Assertions.assertFalse(Evidence.valid(12, new byte[62 * 20]));
        wire.putShort(0, (short) 60001);
        Assertions.assertFalse(Evidence.valid(12, bytes));
        wire.putShort(0, (short) 59000);
        Assertions.assertFalse(Evidence.valid(12, bytes));
        Assertions.assertFalse(Evidence.valid(1, new byte[0]));
    }

    @Test
    void unconfirmedFlagsHaveNoEffect() {
        Trust noFlags = new Trust(0, 0, 0, 0, 0, 0, 0);
        Assertions.assertEquals(noFlags.score(), new Trust(0, 0, 100, 0, 0, 0, 0).score());
        Assertions.assertTrue(new Trust(0, 0, 10, 1, 0, 0, 0).score() < noFlags.score());
        Assertions.assertTrue(new Trust(0, 0, 0, 0, 5, 1, 0).accuracy() > noFlags.accuracy());
        Assertions.assertTrue(new Trust(0, 0, 0, 0, 0, 5, 0).accuracy() < noFlags.accuracy());
    }
}
