package com.openrac.server.game.relay;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.limits.RateLimit;
import com.openrac.common.system.constants.StreamConstants;
import com.openrac.server.SessionTestCase;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.RepeatConstants;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Checks what a queue of unconfirmed movement repeats and what it gives up on.
 */

@DisplayName("Repeat Queue Tests")
class RepeatQueueTests extends SessionTestCase {
    private static final long INTERVAL = 1_000_000_000L / 30; // Between two samples of a player.
    private static final int SOURCES = 23; // The others of a full room.
    private static final int ROOM = 1162 - 5 - 12; // What the head of a bundle leaves of a datagram.

    @Nested
    @DisplayName("Content Tests")
    class ContentTests {
        @Test
        @DisplayName("The oldest samples go until the body fits, and a huge one goes alone")
        void testSize() {
            Session source = open();
            RepeatQueue queue = new RepeatQueue(new LineLoad(new RateLimit(0, 0)));

            for (int i = 1; i <= 4; i++) queue.add(createSample(source, i, 400, 0));

            Assertions.assertEquals(List.of(3, 4), getSequences(queue));
            Assertions.assertEquals(2, queue.getSize());

            // The newest comes even when no bundle can hold it.
            queue.add(createSample(source, 5, 1150, 0));
            Assertions.assertEquals(1150 + 12, take(queue).getFirst().length);
        }

        @Test
        @DisplayName("A sample with more ticks takes the place of a packet's parts")
        void testParts() {
            Session source = open();
            RepeatQueue queue = new RepeatQueue(new LineLoad(new RateLimit(0, 0)));

            // The first part ends with a state, which no other has.
            queue.add(createPart(source, 1, 7, 0x48 | 0x01, 0));
            queue.add(createPart(source, 2, 7, 0x08, 0));
            queue.add(createPart(source, 3, 7, 0x08 | 0x02, 0));
            Assertions.assertEquals(3, queue.takeForTcp(false).size());
            queue.add(createPart(source, 4, 7, 0x88, 0));
            Assertions.assertEquals(List.of(1, 3, 4), getSequences(queue));

            // A spare part goes only one way.
            Assertions.assertEquals(0, queue.takeForTcp(false).size());
            queue.add(createPart(source, 5, 7, 0, 0));
            queue.add(createPart(source, 6, 8, 0x48, 0));
            Assertions.assertEquals(List.of(1, 3, 5, 6), getSequences(queue));
            Assertions.assertEquals(1, queue.takeForTcp(false).size());

            // An ack of a part that is gone still counts.
            queue.confirm(1, 4, 0);
            Assertions.assertEquals(List.of(5, 6), getSequences(queue));

            // Over TCP alone a spare part goes too.
            queue.add(createPart(source, 7, 9, 0x48, 0));
            Assertions.assertEquals(1, queue.takeForTcp(true).size());
        }

        @Test
        @DisplayName("Events of one moment share a datagram")
        void testCopies() {
            Session source = open();
            RepeatQueue queue = new RepeatQueue(new LineLoad(new RateLimit(0, 0)));

            Assertions.assertTrue(queue.takeCopy(createSample(source, 1, 48, 0)));
            Assertions.assertFalse(queue.takeCopy(createSample(source, 2, 48, 0)));
            Assertions.assertFalse(queue.takeCopy(createSample(source, 3, 48, 4_000_000L)));
            Assertions.assertTrue(queue.takeCopy(createSample(source, 4, 48, 5_000_000L)));
        }
    }

    @Nested
    @DisplayName("Confirmation Tests")
    class ConfirmationTests {
        @Test
        @DisplayName("An ack takes everything up to its sample, in the right generation only")
        void testConfirm() {
            Session source = open();
            RepeatQueue queue = new RepeatQueue(new LineLoad(new RateLimit(0, 0)));

            for (int i = 1; i <= 4; i++) queue.add(createSample(source, i, 40, 0));

            queue.confirm(2, 3, 0);
            Assertions.assertEquals(4, queue.getSize());
            queue.confirm(1, 3, 0);
            Assertions.assertEquals(1, queue.getSize());
        }

        @Test
        @DisplayName("TCP gets each sample once, and UDP repeats it until it is confirmed")
        void testTcp() {
            Session source = open();
            RepeatQueue queue = new RepeatQueue(new LineLoad(new RateLimit(0, 0)));

            for (int i = 1; i <= 3; i++) queue.add(createSample(source, i, 40, 0));

            Assertions.assertEquals(3, queue.takeForTcp(false).size());
            Assertions.assertEquals(0, queue.takeForTcp(false).size());

            queue.add(createSample(source, 4, 40, 0));
            queue.confirm(1, 2, 0);
            Assertions.assertEquals(1, queue.takeForTcp(false).size());
            Assertions.assertEquals(List.of(3, 4), getSequences(queue));

            queue.confirm(1, 4, 0);
            queue.add(createSample(source, 5, 40, 0));
            Assertions.assertEquals(1, queue.takeForTcp(false).size());
        }

        @Test
        @DisplayName("A recipient whose acks stop moving gets the samples over TCP too, a distant one does not")
        void testUnanswered() {
            Session source = open();
            RepeatQueue queue = new RepeatQueue(new LineLoad(new RateLimit(0, 0)));

            // Its acks come 20 samples late, for samples that are gone.
            for (int i = 1; i <= 60; i++) {
                queue.add(createSample(source, i, 48, i * INTERVAL));

                if (i > 20) queue.confirm(1, i - 20, 0);
                if (i > 21) Assertions.assertFalse(queue.isUnanswered());
            }

            // The same ack again is no answer.
            for (int i = 61; i <= 70; i++) {
                queue.add(createSample(source, i, 48, i * INTERVAL));
                queue.confirm(1, 40, 0);
                Assertions.assertEquals(i >= 69, queue.isUnanswered());
            }

            // After a pause a source waits for its answer anew.
            queue.confirm(1, 70, 0);
            queue.add(createSample(source, 71, 48, 200 * INTERVAL));
            Assertions.assertFalse(queue.isUnanswered());
        }
    }

    @Nested
    @DisplayName("Repeat Tests")
    class RepeatTests {
        @Test
        @DisplayName("Each sample goes with five datagrams at any price, so four lost in a row do no harm")
        void testRun() {
            Session source = open();
            RepeatQueue queue = new RepeatQueue(new LineLoad(new RateLimit(0, 0)));

            for (int i = 1; i <= 20; i++) {
                queue.add(createSample(source, i, 48, i * INTERVAL));
                Assertions.assertEquals(IntStream.rangeClosed(Math.max(1, i - 4), i).boxed().toList(), getSequences(queue));
            }
        }

        @Test
        @DisplayName("What stays unconfirmed for longer goes along while the budget lasts, without gaps")
        void testLate() {
            Session source = open();
            long start = System.nanoTime();
            // Three late repeats of 62 bytes.
            RepeatQueue queue = new RepeatQueue(new LineLoad(new RateLimit(200, 0)));

            for (int i = 1; i <= 7; i++) {
                queue.add(createSample(source, i, 48, start + i * INTERVAL));
                Assertions.assertEquals(IntStream.rangeClosed(1, i).boxed().toList(), getSequences(queue));
            }

            queue.add(createSample(source, 8, 48, start + 8 * INTERVAL));
            Assertions.assertEquals(List.of(4, 5, 6, 7, 8), getSequences(queue));
            Assertions.assertEquals(8, queue.getSize());
        }

        @Test
        @DisplayName("A long round trip does not cost a full room every repeat")
        void testCost() {
            // Without the budget's limit every sample goes until it is confirmed.
            Assertions.assertEquals(simulate(100, Integer.MAX_VALUE), simulate(100, RepeatConstants.LATE_REPEAT_PER_SECOND));
            Assertions.assertTrue(simulate(300, RepeatConstants.LATE_REPEAT_PER_SECOND) < 3_600_000);
            Assertions.assertTrue(simulate(600, RepeatConstants.LATE_REPEAT_PER_SECOND) < 3_600_000);
            Assertions.assertTrue(simulate(600, Integer.MAX_VALUE) > 5_000_000);
        }
    }

    @Nested
    @DisplayName("Full Line Tests")
    class FullTests {
        @Test
        @DisplayName("A line that fills up gets no old samples again, and a full one none at all")
        void testCrowded() {
            Session source = open();
            LineLoad line = new LineLoad(new RateLimit(1_000_000, 1_000_000));
            RepeatQueue queue = new RepeatQueue(line);
            int sequence = 0;

            queue.add(createSample(source, ++sequence, 40, 0));
            queue.confirm(1, sequence, 50_000_000L);

            // Acks that stay late for long enough, and later once more.
            long now = fill(queue, source, sequence, 100_000_000L);
            sequence += 3;
            queue.add(createSample(source, ++sequence, 40, now));
            queue.add(createSample(source, ++sequence, 40, now + 100_000_000L));
            queue.add(createSample(source, ++sequence, 40, now + RepeatConstants.FREE_REPEAT_NANOS));
            Assertions.assertEquals(List.of(sequence - 1, sequence), getSequences(queue));

            now = fill(queue, source, sequence, now + RepeatConstants.CROWDED_SETTLE_NANOS);
            sequence += 3;
            queue.add(createSample(source, ++sequence, 40, now));
            queue.add(createSample(source, ++sequence, 40, now + 1));
            Assertions.assertEquals(List.of(sequence), getSequences(queue));
        }

        @Test
        @DisplayName("A line so full that acks come after their samples are gone counts as full too")
        void testLongQueue() {
            Session source = open();
            LineLoad line = new LineLoad(new RateLimit(0, 0));
            RepeatQueue queue = new RepeatQueue(line);
            long step = 16_000_000L;
            // So many samples later the acks come.
            int behind = 40;
            int sequence = 0;
            long now = 0;

            queue.add(createSample(source, ++sequence, 40, now));
            queue.confirm(1, sequence, now + step);

            for (long end = RepeatConstants.CROWDED_LATE_NANOS + 2 * behind * step; now < end;) {
                now += step;
                queue.add(createSample(source, ++sequence, 40, now));

                // The first ones are still on their way.
                if (sequence > behind + 1) queue.confirm(1, sequence - behind, now);
            }

            Assertions.assertTrue(line.isCrowded(now));
        }
    }

    /**
     * Plays ten seconds of a full room for one player who loses nothing.
     * @param roundTrip The player's round trip in milliseconds.
     * @param budget The bytes of late repeats per second.
     * @return What the server sent the player, in bits per second with every header.
     */

    private long simulate(int roundTrip, int budget) {
        long start = System.nanoTime();
        LineLoad line = new LineLoad(new RateLimit(Math.max(budget, RepeatConstants.LATE_REPEAT_BURST), budget));
        List<RepeatQueue> queues = Stream.generate(() -> new RepeatQueue(line)).limit(SOURCES).toList();
        Session source = open();
        long bytes = 0;

        for (int step = 0; step < 390 * SOURCES; step++) {
            long now = start + step * INTERVAL / SOURCES;
            int sequence = step / SOURCES + 1;
            RepeatQueue queue = queues.get(step % SOURCES);

            // When the player's last datagram that is here by now left.
            long sent = (now - start - roundTrip * 500_000L) / INTERVAL * INTERVAL;
            // It confirms what the player had by then.
            long confirmed = (sent - roundTrip * 500_000L - step % SOURCES * INTERVAL / SOURCES) / INTERVAL + 1;

            if (sent >= roundTrip * 500_000L) queue.confirm(1, (int) confirmed, now);

            queue.add(createSample(source, sequence, 48, now));

            byte[] body = StateBundle.serialize(new StateBundle.Ack(0, 1, 1), take(queue));

            // The first three seconds spend the burst.
            if (step >= 90 * SOURCES) bytes += 28 + 38 + body.length;
        }

        return bytes * 8 / 10;
    }

    /**
     * Lets three samples be confirmed late, one after the other.
     * @param queue A queue.
     * @param source The samples' sender.
     * @param sequence The last sequence before them.
     * @param now The time in nanoseconds.
     * @return The time after the last ack.
     */

    private static long fill(RepeatQueue queue, Session source, int sequence, long now) {
        long time = now;

        for (int i = 1; i <= 3; i++) {
            queue.add(createSample(source, sequence + i, 40, time));
            time += 600_000_000L;
            queue.confirm(1, sequence + i, time);
        }

        return time;
    }

    /**
     * @param queue A queue.
     * @return The samples of its next datagram.
     */

    private static List<byte[]> take(RepeatQueue queue) {
        return queue.take(ROOM, RelayState.Delivery::getBody);
    }

    /**
     * @param queue A queue.
     * @return The sequences its next datagram carries.
     */

    private static List<Integer> getSequences(RepeatQueue queue) {
        return take(queue).stream().map(sample -> ByteBuffer.wrap(sample).getInt(4)).toList();
    }

    /**
     * @param source The session that sent it.
     * @param sequence Its sequence.
     * @param length The payload's length in bytes.
     * @param now When it arrived, in nanoseconds.
     * @return A sample of generation 1.
     */

    private static RelayState.Delivery createSample(Session source, int sequence, int length, long now) {
        return createSample(source, sequence, new byte[length], now);
    }

    /**
     * @param source The session that sent it.
     * @param sequence Its sequence.
     * @param number The movement packet's number.
     * @param flags Its flags.
     * @param now When it arrived, in nanoseconds.
     * @return A sample of a movement packet, or of a part of it.
     */

    private static RelayState.Delivery createPart(Session source, int sequence, int number, int flags, long now) {
        byte[] data = new byte[48];

        data[4 + StreamConstants.NUMBER_OFFSET] = (byte) number;
        data[4 + StreamConstants.ORDINAL_OFFSET] = (byte) flags;

        return createSample(source, sequence, data, now);
    }

    /**
     * @param source The session that sent it.
     * @param sequence Its sequence.
     * @param data The payload, whose first bytes are filled in.
     * @param now When it arrived, in nanoseconds.
     * @return A sample of generation 1.
     */

    private static RelayState.Delivery createSample(Session source, int sequence, byte[] data, long now) {
        // Movement: typed, unreliable, class 2, channel 9.
        System.arraycopy(new byte[] {10, 0, 2, 9}, 0, data, 0, 4);

        return new RelayState(null, 1, sequence, now, true).new Delivery(new RelayFrame(source, data), data, 0);
    }
}
