package com.openrac.server.game.fairplay;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.model.fairplay.Evidence;
import com.openrac.common.model.fairplay.Trust;
import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.system.constants.EvidenceConstants;

import java.nio.ByteBuffer;

/** Checks traffic silence, idle summaries and sample bounds. */

@DisplayName("Traffic Gaps")
class TrafficGapsTests {
    private static final long SECOND = 1_000_000_000L;

    @Test
    @DisplayName("Network silence is not idle and aSeat is independent")
    void testNetworkSilenceIsNotIdleAndASeatIsIndependent() {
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
        long last = Long.MAX_VALUE - 30 * SECOND + 125 * SECOND;
        Assertions.assertTrue(gaps.idle(9, 1, last));
        Assertions.assertFalse(gaps.idle(9, 2, last));
        Assertions.assertFalse(gaps.idle(9, 1, last + 3 * SECOND));
        gaps.activity(9, 1, true, last);
        Assertions.assertFalse(gaps.idle(9, 1, last));
        TrafficGaps silent = new TrafficGaps();
        for (int second = 0; second <= 240; second++) {
            if (second > 40 && second < 160) continue;
            long now = second * SECOND;
            Assertions.assertEquals(second == 160 ? 120000 : 0, silent.movement(1, now));
            if (second % 5 == 0) Assertions.assertEquals(0, silent.activity(1, 2, false, now));
        }
    }

    @Test
    @DisplayName("Delayed and lost packets or missing input summaries do not trigger")
    void testDelayedAndLostPacketsOrMissingInputSummariesDoNotTrigger() {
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
    @DisplayName("Bounded rows in descending age with an exact trigger")
    void testBoundedRowsInDescendingAgeWithAnExactTrigger() {
        byte[] bytes = new byte[61 * 20];
        ByteBuffer wire = ByteBuffer.wrap(bytes);
        for (int i = 0; i < 61; i++) wire.putShort(i * 20, (short) (60000 - 1000 * i));
        bytes[bytes.length - 7] = 12;
        Assertions.assertTrue(Evidence.isValid(OnlineGame.UP_YOUR_ARSENAL, 12, bytes));
        Assertions.assertFalse(Evidence.isValid(OnlineGame.UP_YOUR_ARSENAL, 4, bytes));
        Assertions.assertFalse(Evidence.isValid(OnlineGame.UP_YOUR_ARSENAL, 12, new byte[62 * 20]));
        wire.putShort(0, (short) 60001);
        Assertions.assertFalse(Evidence.isValid(OnlineGame.UP_YOUR_ARSENAL, 12, bytes));
        wire.putShort(0, (short) 59000);
        Assertions.assertFalse(Evidence.isValid(OnlineGame.UP_YOUR_ARSENAL, 12, bytes));
        Assertions.assertFalse(Evidence.isValid(OnlineGame.UP_YOUR_ARSENAL, 1, new byte[0]));
    }

    @Test
    @DisplayName("A weapon only Deadlocked has passes in its samples alone")
    void testWeaponsOfEachGame() {
        byte[] row = new byte[EvidenceConstants.ROW_BYTES];
        row[EvidenceConstants.MASK_OFFSET] = 12;
        row[EvidenceConstants.WEAPON_OFFSET] = EvidenceConstants.DEADLOCKED_MAX_WEAPON;

        Assertions.assertTrue(Evidence.isValid(OnlineGame.DEADLOCKED, 12, row));
        Assertions.assertFalse(Evidence.isValid(OnlineGame.UP_YOUR_ARSENAL, 12, row));

        row[EvidenceConstants.WEAPON_OFFSET]++;

        Assertions.assertFalse(Evidence.isValid(OnlineGame.DEADLOCKED, 12, row));
    }

    @Test
    @DisplayName("A claim from the split screen's copy of an arena is of the same map")
    void testSplitScreenArena() {
        PlayerClaim claim = new PlayerClaim(1, 0, 61, 3, 12, 0, new byte[0]);

        Assertions.assertTrue(claim.isFrom(OnlineGame.DEADLOCKED, 41, 3));
        Assertions.assertFalse(claim.isFrom(OnlineGame.DEADLOCKED, 42, 3));
        Assertions.assertFalse(claim.isFrom(OnlineGame.DEADLOCKED, 41, 2));
    }

    @Test
    @DisplayName("Unconfirmed flags have no effect")
    void testUnconfirmedFlagsHaveNoEffect() {
        Trust noFlags = new Trust(0, 0, 0, 0, 0, 0, 0);
        Assertions.assertEquals(noFlags.score(), new Trust(0, 0, 100, 0, 0, 0, 0).score());
        Assertions.assertTrue(new Trust(0, 0, 10, 1, 0, 0, 0).score() < noFlags.score());
        Assertions.assertTrue(new Trust(0, 0, 0, 0, 5, 1, 0).accuracy() > noFlags.accuracy());
        Assertions.assertTrue(new Trust(0, 0, 0, 0, 0, 5, 0).accuracy() < noFlags.accuracy());
    }
}
