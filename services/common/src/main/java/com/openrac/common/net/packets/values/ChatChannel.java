package com.openrac.common.net.packets.values;

import com.openrac.common.utils.EnumUtils;

/**
 * The audiences of a CHAT2 packet.
 */

public enum ChatChannel {
    LOBBY, // The public room of a player outside a party.
    PARTY, // Every member of the sender's party.
    TEAM; // The members on the sender's team.

    /**
     * Resolves a chat channel from its byte.
     * @param id The channel byte read from the wire.
     * @return The matching channel, or null if the byte is out of range.
     */

    public static ChatChannel get(int id) {
        return EnumUtils.get(values(), id);
    }
}
