package com.openrac.common.net.packets.model.rac4;

import com.openrac.common.utils.EnumUtils;

/**
 * Deadlocked's application channels: the channel byte of a room packet whose class is
 * {@link com.openrac.common.system.constants.NetworkConstants#ROOM_CHANNEL_CLASS}. The ordinal is the
 * game's own number. The first sixteen that a match uses carry what Up Your Arsenal's carry, which
 * {@link com.openrac.common.net.packets.model.relay.RoomChannel} names.
 */

public enum RoomChannel {
    PLAYER_STATE_CHANGE,
    DAMAGE_EVENT,
    PROXIMITY_TRIGGER,
    VEHICLE_UPDATE,
    PLAYER_KILLED,
    MATCH_STATE, // The match's state with every score table.
    UNUSED_6,
    UNUSED_7,
    UNUSED_8,
    PLAYER_STATE_STREAM,
    PLAYER_SPAWN,
    OBJECT_LINK,
    GUBER_EVENT, // What happens to the game's own network objects, vehicles and nodes included.
    HIT_CLAIM, // The port's own: what a shooter hit.
    WEAPON_FIRE,
    KNOCKBACK,
    JUGGERNAUT, // Who carries the title now.
    PLAY_ON_ALONE, // The named client goes on offline.
    UNUSED_18,
    ROOM_JOIN_REQUEST,
    SLOT_UPDATE,
    ROOM_JOIN_ANSWER,
    TALKING_FLAG,
    MATCH_RULES;

    /**
     * Resolves a channel from its byte.
     * @param id The channel byte read from a room packet.
     * @return The matching channel, or null if the byte is out of range.
     */

    public static RoomChannel get(int id) {
        return EnumUtils.get(values(), id);
    }
}
