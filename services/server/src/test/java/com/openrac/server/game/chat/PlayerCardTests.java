package com.openrac.server.game.chat;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutputBuffer;

import java.nio.BufferUnderflowException;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * Checks that a player card is read completely or not at all, and what others are told of it.
 */

@DisplayName("Player Card Tests")
class PlayerCardTests {
    // An empty label is written as a length of -1.
    private static final byte[] VISIBLE = HexFormat.of().parseHex("02ffff04000131" + "00056c6f63616c" + "00" + "00046e6f6e65" + "01");
    private static final byte[] HIDDEN = HexFormat.of().parseHex("02ffff04000131" + "00056c6f63616c" + "00" + "00046e6f6e65" + "00");

    /**
     * @param card The card to show others, or null.
     * @return The bytes they are sent.
     */

    private static byte[] publish(PlayerCard card) {
        OutputBuffer buffer = new OutputBuffer();

        PlayerCard.publish(buffer, card);

        return buffer.toByteArray();
    }

    @Nested
    @DisplayName("Reading")
    class Reading {
        @Test
        @DisplayName("Every field of a card is read")
        void testFields() {
            InputBuffer payload = new InputBuffer(VISIBLE);

            Assertions.assertEquals(new PlayerCard(2, "", 4, "1", "local", false, "none", true), PlayerCard.read(payload));
            Assertions.assertEquals(0, payload.size());
        }

        @Test
        @DisplayName("A card cut short anywhere is refused")
        void testTruncated() {
            for (int length = 0; length < VISIBLE.length; length++) {
                InputBuffer payload = new InputBuffer(Arrays.copyOf(VISIBLE, length));

                Assertions.assertThrows(BufferUnderflowException.class, () -> PlayerCard.read(payload));
            }
        }

        @Test
        @DisplayName("A field longer than its limit is refused")
        void testLongField() {
            byte[] card = HexFormat.of().parseHex("020014040001310005" + "6c6f63616c" + "0000046e6f6e6501");

            Assertions.assertThrows(BufferUnderflowException.class, () -> PlayerCard.read(new InputBuffer(card)));
        }

        @Test
        @DisplayName("A card with anything after it is refused")
        void testTrailing() {
            Assertions.assertNull(PlayerCard.read(new InputBuffer(Arrays.copyOf(VISIBLE, VISIBLE.length + 1))));
        }
    }

    @Nested
    @DisplayName("Publishing")
    class Publishing {
        @Test
        @DisplayName("A visible card is shown without its visibility byte")
        void testVisible() {
            byte[] bytes = publish(PlayerCard.read(new InputBuffer(VISIBLE)));

            Assertions.assertEquals(2, bytes[0]);
            Assertions.assertArrayEquals(Arrays.copyOf(VISIBLE, VISIBLE.length - 1), Arrays.copyOfRange(bytes, 1, bytes.length));
        }

        @Test
        @DisplayName("A hidden or missing card shows nothing but its state")
        void testHidden() {
            Assertions.assertArrayEquals(new byte[]{1}, publish(PlayerCard.read(new InputBuffer(HIDDEN))));
            Assertions.assertArrayEquals(new byte[]{0}, publish(null));
        }
    }
}
