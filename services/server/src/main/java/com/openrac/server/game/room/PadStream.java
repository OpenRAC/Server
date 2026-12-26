package com.openrac.server.game.room;

import com.openrac.common.system.constants.StreamConstants;
import com.openrac.server.system.constants.MessageConstants;

/**
 * Checks a player's movement, whose buttons and sticks are packed bit by bit. The online games pack
 * them the same way.
 */

public final class PadStream {
    private PadStream() {}

    /**
     * Checks a movement packet. Three continuations signal a literal with four more bits.
     * @param message The message.
     * @param size The body size after the channel byte.
     * @return Whether the packed size matches what its flags announce.
     */

    public static boolean isValid(GameMessage message, int size) {
        // The fixed header is 32 bytes.
        if (size < MessageConstants.STREAM_HEADER_BYTES) return false;

        int flags = message.getByte(MessageConstants.STREAM_FLAGS_OFFSET);
        int bits = 0;

        for (int mask = flags >> 4 & (1 << getTicks(flags)) - 1; mask != 0; mask >>= 1) {
            // Only flagged fields are packed.
            if ((mask & 1) == 0) continue;

            for (int i = 0; i < 3; i++) {
                bits += 4;

                // The packed bits may not run past the end.
                if (MessageConstants.STREAM_HEADER_BYTES + bits / 8 >= size) return false;

                int stop = message.getByte(2 + MessageConstants.STREAM_HEADER_BYTES + bits / 8) & 128 >> bits % 8;
                bits++;

                // A stop bit ends the field early.
                if (stop != 0) break;

                // Three continuations signal four more literal bits.
                if (i == 2) bits += 4;
            }
        }

        int end = MessageConstants.STREAM_HEADER_BYTES + (bits + 7) / 8;

        // Some packets end with a full state.
        return size == (hasState(message) ? end + MessageConstants.STREAM_STATE_BYTES : end);
    }

    /**
     * Counts the ticks of a movement packet that are real. Only those have packed fields.
     * @param flags Its flags byte.
     * @return All four, or fewer for a part.
     */

    private static int getTicks(int flags) {
        // The whole packet uses these bits otherwise.
        if ((flags & StreamConstants.VIEW_MASK) != StreamConstants.PART) return StreamConstants.TICKS;

        // Three has the top bit, one only the next.
        return switch (flags & StreamConstants.ODD_MASK) {
            case 0 -> 2;
            case StreamConstants.ONE_TICK -> 1;
            default -> 3;
        };
    }

    /**
     * @param message A movement packet.
     * @return Whether the player's full state follows the packed fields.
     */

    private static boolean hasState(GameMessage message) {
        return (message.getByte(MessageConstants.STREAM_FLAGS_OFFSET) & StreamConstants.FULL) != 0;
    }

    /**
     * @param message A valid movement packet.
     * @param size The body size after the channel byte.
     * @return Whether the place in its full state is real, if it has one.
     */

    public static boolean isStateFinite(GameMessage message, int size) {
        return !hasState(message) || message.isFinite(size - MessageConstants.STREAM_PLACE_BYTES, 3);
    }
}
