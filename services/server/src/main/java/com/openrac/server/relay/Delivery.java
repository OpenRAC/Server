package com.openrac.server.relay;

/**
 * What a relayed frame may suffer on its way, by what it carries. The server reads the kind byte
 * the game's port puts first, so it never guesses about the rest of the payload.
 */

public enum Delivery {
    RELIABLE, // Events and objects: every one arrives, in order.
    REPLACEABLE, // Movement: a newer frame of its sender and channel replaces it.
    UNKNOWN // No kind the server knows: treated as reliable, limited only against floods.
}
