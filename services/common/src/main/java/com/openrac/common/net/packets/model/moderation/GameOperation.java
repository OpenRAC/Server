package com.openrac.common.net.packets.model.moderation;

/**
 * Actions requested by players through a managed region. The ordinal is a wire byte, so values are
 * only ever appended.
 */

public enum GameOperation {
    KICK, // Out of the room.
    MUTE_CHAT,
    MUTE_VOICE,
    BAN_KEY, // By player key.
    BAN_DEVICE, // By installation.
    BAN_PREFIX, // By network.
    REPORT, // Ask staff to look.
    GRANT, // Give a role on this server.
    REVOKE, // Take that role away.
    LOCAL_AUDIT // The server records something it did by itself.
}
