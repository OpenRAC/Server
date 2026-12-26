package com.openrac.server.game.relay;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Checks how a bundle of movement is read, and what is no bundle at all.
 */

@DisplayName("State Bundle Tests")
class StateBundleTests {
    @Test
    @DisplayName("A bundle survives the round trip")
    void testRoundTrip() {
        byte[] first = createSample(3, 8, 20);
        byte[] second = createSample(4, 1, 13);
        byte[] body = StateBundle.serialize(new StateBundle.Ack(0, 3, -1), List.of(first, second));
        StateBundle bundle = StateBundle.read(body);

        Assertions.assertEquals(5 + 12 + 2 + 20 + 2 + 13, body.length);
        Assertions.assertEquals(List.of(new StateBundle.Ack(0, 3, -1)), bundle.acks());
        Assertions.assertArrayEquals(first, bundle.samples().getFirst().body());
        Assertions.assertEquals(4, bundle.samples().getLast().getGeneration());
        Assertions.assertEquals(1, bundle.samples().getLast().getSequence());
        Assertions.assertEquals(List.of(), StateBundle.read(StateBundle.serialize(null, List.of(first))).acks());
    }

    /**
     * Rejects malformed or excessive input as one unit.
     */

    @Nested
    @DisplayName("Input bounds")
    class InputTests {
        @Test
        @DisplayName("A bundle holds one window even with tiny samples")
        void testWindow() {
            byte[] sample = createSample(3, 1, 13);

            Assertions.assertEquals(32, StateBundle.read(StateBundle.serialize(null, Collections.nCopies(32, sample))).samples().size());
            Assertions.assertNull(StateBundle.read(StateBundle.serialize(null, Collections.nCopies(33, sample))));
        }

        @Test
        @DisplayName("A malformed bundle is refused whole")
        void testMalformed() {
            byte[] body = StateBundle.serialize(new StateBundle.Ack(0, 3, 1), List.of(createSample(3, 8, 20)));

            for (int length = 0; length < body.length; length++) Assertions.assertNull(StateBundle.read(Arrays.copyOf(body, length)), "Cut to " + length);

            // One stray byte is no sample.
            Assertions.assertNull(StateBundle.read(Arrays.copyOf(body, body.length + 1)));
            Assertions.assertNull(StateBundle.read(StateBundle.serialize(null, List.of(createSample(3, 8, 12)))));
            Assertions.assertNull(StateBundle.read(StateBundle.serialize(null, List.of(createSample(3, 8, 1156)))));
            Assertions.assertNotNull(StateBundle.read(StateBundle.serialize(null, List.of(createSample(3, 8, 1155)))));

            byte[] acks = ByteBuffer.allocate(5 + 25 * 12 + 2 + 20).put(4, (byte) 25).putShort(5 + 25 * 12, (short) 20).array();
            Assertions.assertNull(StateBundle.read(acks));

            byte[] generation = body.clone();
            generation[3] = 1;
            Assertions.assertNull(StateBundle.read(generation));
        }
    }

    /**
     * @param generation A movement generation.
     * @param sequence A movement sequence.
     * @param length The sample's length in bytes.
     * @return A stamped sample.
     */

    private static byte[] createSample(int generation, int sequence, int length) {
        return ByteBuffer.allocate(length).putInt(generation).putInt(sequence).array();
    }
}
