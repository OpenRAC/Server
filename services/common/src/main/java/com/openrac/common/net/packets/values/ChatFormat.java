package com.openrac.common.net.packets.values;

import com.openrac.common.utils.EnumUtils;

/**
 * How the body of a CHAT2 packet is written.
 */

public enum ChatFormat {
    TEXT, // UTF-8 the player typed.
    QUICK; // One byte, the number of a phrase every client has.

    /**
     * Resolves a chat format from its byte.
     * @param id The format byte read from the wire.
     * @return The matching format, or null if the byte is out of range.
     */

    public static ChatFormat get(int id) {
        return EnumUtils.get(values(), id);
    }
}
