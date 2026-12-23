package com.openrac.server.net.packets.model;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.server.system.constants.ModerationConstants;
import com.openrac.server.utils.TextUtils;

import java.nio.BufferUnderflowException;

/**
 * Reads the fields the moderation packets share. A wrong one throws a
 * {@link BufferUnderflowException}, like a packet cut short.
 */

public final class PacketFields {
    private PacketFields() {}

    /**
     * Rejects a packet that no client of ours sends.
     * @param valid Whether the fields so far make sense.
     */

    public static void require(boolean valid) {
        // The packet handler treats this as a malformed packet.
        if (!valid) throw new BufferUnderflowException();
    }

    /**
     * Reads a text that will be shown on one line.
     * @param payload The packet's payload.
     * @param limit The most encoded bytes it may have.
     * @param optional Whether it may be blank.
     * @return The text, without control or invisible characters.
     */

    public static String readText(InputBuffer payload, int limit, boolean optional) {
        String text = payload.readStrictString(limit);

        require((optional || !text.isBlank()) && text.codePoints().noneMatch(TextUtils::isControl));

        return text;
    }

    /**
     * Reads how long a sanction lasts. The game's menu offers these lengths and no others.
     * @param payload The packet's payload.
     * @return The minutes, 0 for good.
     */

    public static int readDuration(InputBuffer payload) {
        int minutes = payload.readInt();

        require(ModerationConstants.SANCTION_MINUTES.contains(minutes));

        return minutes;
    }

    /**
     * Reads a yes or no.
     * @param payload The packet's payload.
     * @return Whether it is set.
     */

    public static boolean readFlag(InputBuffer payload) {
        int flag = payload.readUnsignedByte();

        require(flag <= 1);

        return flag == 1;
    }
}
