package com.openrac.common.net.packets.values;

/**
 * How much of a player's CARD the others are shown.
 */

public enum CardState {
    ABSENT, // The player sent none.
    HIDDEN, // The player keeps its fields private.
    VISIBLE // The fields follow.
}
