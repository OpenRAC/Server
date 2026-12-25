package com.openrac.common.net.packets.model.relay;

import com.openrac.common.utils.EnumUtils;

/**
 * Up Your Arsenal's application channels: the channel byte of a room packet whose class is
 * {@link com.openrac.common.system.constants.NetworkConstants#ROOM_CHANNEL_CLASS}. The ordinal is the game's own number.
 */

public enum RoomChannel {
    PLAYER_STATE_CHANGE, // A player's command with its position; the next replaces it.
    DAMAGE_EVENT,
    PROXIMITY_TRIGGER,
    VEHICLE_UPDATE,
    PLAYER_KILLED,
    MATCH_STATE,
    UNUSED_6,
    UNIT_MESSAGE,
    UNUSED_8,
    PLAYER_STATE_STREAM, // Four pad samples and a position, per local player.
    PLAYER_SPAWN,
    OBJECT_LINK,
    DELAYED_DIRECTED_MESSAGE,
    HIT_CLAIM, // The port's own: what a shooter hit.
    WEAPON_FIRE,
    KNOCKBACK,
    ROOM_JOIN_REQUEST,
    SLOT_UPDATE,
    ROOM_JOIN_ANSWER,
    TALKING_FLAG;

    /**
     * Resolves a channel from its byte.
     * @param id The channel byte read from a room packet.
     * @return The matching channel, or null if the byte is out of range.
     */

    public static RoomChannel get(int id) {
        return EnumUtils.get(values(), id);
    }
}
