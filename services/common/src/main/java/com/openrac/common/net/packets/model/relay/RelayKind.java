package com.openrac.common.net.packets.model.relay;

import com.openrac.common.utils.EnumUtils;

/**
 * The first byte of a RELAY payload from Up Your Arsenal's port, the one game that relays. The
 * server reads it to tell game state a newer frame replaces from events that must all arrive, and
 * to know which kinds only a host sends. The ordinal is the byte, so values are only appended.
 */

public enum RelayKind {
    NONE, // Not a kind: byte 0 is never sent.
    ROOM_PACKET, // A room message: class byte, channel byte, then the message.
    OBJECT, // A net object created or changed.
    OBJECT_RELEASE, // A net object destroyed.
    OBJECT_WIDE, // The settings object's slots past 8, ahead of the object.
    MATCH_END_WIDE, // The end message's slots past 8, ahead of the message.
    ROOM_STATE, // The host's room: members, teams and readiness.
    ROOM_REQUEST, // A member asks the host's room for a change.
    REPLAY, // Empty: asks the publisher for a directed copy of its current objects.
    KINDS, // Empty or one byte: the sender takes typed room packets.
    /* A room packet with the game's send flags byte ahead of the class byte. */
    TYPED,
    WORLD_REQUEST, // Asks the host for the running match, for a late player.
    WORLD; // One part of the host's answer.

    /**
     * Resolves a relay kind from its byte.
     * @param id The kind byte read from a relay payload.
     * @return The matching kind, or null for NONE or a byte out of range.
     */

    public static RelayKind get(int id) {
        // Zero is never sent, so it names no kind either.
        return id == NONE.ordinal() ? null : EnumUtils.get(values(), id);
    }
}
