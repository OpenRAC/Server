package com.openrac.common.net.packets.values;

/**
 * Voice feedback codes carried by a STATUS datagram.
 */

public enum VoiceStatus {
    NONE, // Unused, so that the codes keep their shipped values.
    BUSY, // Too many players are speaking, the frame was not forwarded.
    MUTED // The operator muted this player, the frame was not forwarded.
}
