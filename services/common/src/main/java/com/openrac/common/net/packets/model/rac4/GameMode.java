package com.openrac.common.net.packets.model.rac4;

import com.openrac.common.utils.EnumUtils;

/**
 * Deadlocked's multiplayer modes. The ordinal is the game's own number, so values are only ever
 * appended.
 */

public enum GameMode {
    CONQUEST,
    CAPTURE_THE_FLAG,
    DEATHMATCH,
    KING_OF_THE_HILL,
    JUGGERNAUT;

    /**
     * Resolves a mode from the game's number.
     * @param id The mode byte read from the game's settings.
     * @return The matching mode, or null if the number is out of range.
     */

    public static GameMode get(int id) {
        return EnumUtils.get(values(), id);
    }
}
