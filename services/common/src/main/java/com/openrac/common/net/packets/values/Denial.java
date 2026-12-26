package com.openrac.common.net.packets.values;

/**
 * Why a player may not join a listed game, as its row in LIST2 says it.
 */

public enum Denial {
    NONE, // It may join.
    TRUST, // The game takes trusted players only.
    PLATFORM, // Its device is not allowed.
    INPUT, // Its controller is not allowed.
    MEASURING, // A round trip is not measured yet.
    PING, // The round trip is too long.
    PROTOCOL, // It speaks another relay protocol.
    WIDTH, // Its game shows fewer players than the room holds.
    DISC, // The campaign runs on another disc.
    BUILD // The campaign runs on another build of the game.
}
