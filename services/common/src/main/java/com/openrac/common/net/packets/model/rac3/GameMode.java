package com.openrac.common.net.packets.model.rac3;

/**
 * Up Your Arsenal's multiplayer modes. The ordinal is the game's own number, so values are only
 * ever appended.
 */

public enum GameMode {
    SIEGE,
    CAPTURE_THE_FLAG,
    DEATHMATCH;

    /**
     * Resolves a mode from the game's number.
     * @param id The mode word read from the game's settings.
     * @return The matching mode, or null if the number is out of range.
     */

    public static GameMode get(int id) {
        GameMode[] all = values();

        // Past either end is no mode the game has.
        if (id < 0 || id >= all.length) return null;

        return all[id];
    }
}
