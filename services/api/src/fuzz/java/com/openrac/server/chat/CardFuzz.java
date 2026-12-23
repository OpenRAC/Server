package com.openrac.server.chat;

import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutputBuffer;

import java.nio.BufferUnderflowException;

/** A card must parse completely before the public projection is available. */
public final class CardFuzz {
    /** Exercise both the private and the public card formats. */
    public static void fuzzerTestOneInput(byte[] bytes) {
        InputBuffer input = new InputBuffer(bytes);
        try {
            PlayerCard card = PlayerCard.read(input);
            if (card == null) return;
            if (input.size() != 0) throw new AssertionError();
            PlayerCard.publish(new OutputBuffer(), card);
        } catch (BufferUnderflowException refused) {
            // Invalid string lengths and text reject the whole card.
        }
    }
}
