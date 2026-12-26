package com.openrac.server.game.party;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.server.SecureTestCase;
import com.openrac.server.game.relay.Downlink;
import com.openrac.server.game.relay.RelayFrame;
import com.openrac.server.game.relay.RelayPayloads;
import com.openrac.server.game.relay.RelayState;
import com.openrac.server.game.relay.StateBundle;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.RepeatConstants;

import java.util.List;

/**
 * Checks which parts of movement a line loses when it fills up, whoever's acks tell it.
 */

@DisplayName("Crowded Line Tests")
class CrowdedLineTests extends SecureTestCase {
    private static final int REPEATS = CapabilityConstants.EXT_SECURE_UDP | CapabilityConstants.EXT_RELAY_STATE | CapabilityConstants.EXT_STATE_REPEAT;
    private static final int FLAGS = 26; // Where a plain payload tells its ticks.
    private static final int ONE_TICK = 0x48;
    private static final int TWO_TICKS = 0x08;
    private static final long MILLI = 1_000_000L;

    private final MovementLedger ledger = new MovementLedger();
    private int sequence;
    private long now;

    /**
     * Checks which parts survive changes in line quality.
     */

    @Nested
    @DisplayName("Part delivery")
    class PartTests {
        @Test
        @DisplayName("First the spare ticks go, then every part but the ones with a state")
        void testParts() throws Exception {
            Session source = new SecurePeer(REPEATS).session;
            Session other = new SecurePeer(REPEATS).session;
            Session recipient = new SecurePeer(REPEATS).session;

            ledger.begin(1, List.of(source, other, recipient));
            answer(source, recipient, 40 * MILLI, 40 * MILLI);
            Assertions.assertTrue(isDue(recipient, other, ONE_TICK));

            // One player's late acks speak for the whole line.
            answer(source, recipient, 200 * MILLI, RepeatConstants.CROWDED_LATE_NANOS);
            Assertions.assertFalse(isDue(recipient, other, ONE_TICK));
            Assertions.assertTrue(isDue(recipient, other, TWO_TICKS));

            answer(source, recipient, 200 * MILLI, RepeatConstants.CROWDED_SETTLE_NANOS + RepeatConstants.CROWDED_LATE_NANOS);
            Assertions.assertFalse(isDue(recipient, other, TWO_TICKS));
            Assertions.assertTrue(isDue(recipient, other, TWO_TICKS | 1));

            // It goes back the same way.
            now += RepeatConstants.CROWDED_FIRST_NANOS;
            Assertions.assertTrue(isDue(recipient, other, TWO_TICKS));
            Assertions.assertFalse(isDue(recipient, other, ONE_TICK));
            now += RepeatConstants.CROWDED_FIRST_NANOS;
            Assertions.assertTrue(isDue(recipient, other, ONE_TICK));
        }
    }

    /**
     * Has samples confirmed one after the other.
     * @param source Who sent them.
     * @param recipient Who confirms them.
     * @param took What each ack takes in nanoseconds.
     * @param length For how long at least.
     */

    private void answer(Session source, Session recipient, long took, long length) {
        Downlink downlink = ledger.getDownlink(recipient, recipient.getDatagrams().getSecure());

        for (long end = now + length; now <= end;) {
            byte[] data = RelayPayloads.createMovement(0, 0);

            downlink.add(new RelayState(null, 1, ++sequence, now, true).new Delivery(new RelayFrame(source, data), data, 0));
            downlink.take(null, now);
            now += took;
            ledger.confirm(recipient, List.of(new StateBundle.Ack(source.getId(), 1, sequence)), now);
        }
    }

    /**
     * @param recipient A member.
     * @param source The member a part comes from.
     * @param flags What the part says about its ticks.
     * @return Whether the part goes to the recipient now.
     */

    private boolean isDue(Session recipient, Session source, int flags) {
        byte[] data = RelayPayloads.createMovement(0, 0);

        data[FLAGS] = (byte) flags;

        return ledger.isPartDue(ledger.getDownlink(recipient, recipient.getDatagrams().getSecure()), 0, new RelayFrame(source, data), now);
    }
}
