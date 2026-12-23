package com.openrac.server.game.relay;

/**
 * What a relayed frame may suffer on its way, by what it carries. The server reads the kind byte
 * the game's port puts first, so it never guesses about the rest of the payload.
 */

public enum Delivery {
    RELIABLE, // Events and objects: every one arrives, in order.
    REPLACEABLE, // Movement: a newer frame of the same stream replaces it.
    UNKNOWN // Unrecognised kind: treated as reliable, flood-limited only.
}
