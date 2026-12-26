package com.openrac.server.game.rac4;

import com.openrac.common.net.packets.model.rac4.RoomChannel;

/**
 * What the relay has to know of Deadlocked's channels before it reads a message.
 */

public final class ArenaChannels {
    private ArenaChannels() {}

    /**
     * @param id A room packet's channel byte, or -1.
     * @return Whether Up Your Arsenal has the same channel under the same number.
     */

    public static boolean isShared(int id) {
        return id < RoomChannel.JUGGERNAUT.ordinal();
    }

    /**
     * @param id A room packet's channel byte, or -1.
     * @return Whether it says who talks right now.
     */

    public static boolean isTalking(int id) {
        return id == RoomChannel.TALKING_FLAG.ordinal();
    }

    /**
     * @param id A room packet's channel byte, or -1.
     * @return Its name for log lines, or null for one the game does not have.
     */

    public static String getName(int id) {
        RoomChannel channel = RoomChannel.get(id);

        return channel == null ? null : channel.name();
    }
}
