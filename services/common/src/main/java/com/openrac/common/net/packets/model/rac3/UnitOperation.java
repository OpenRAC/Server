package com.openrac.common.net.packets.model.rac3;

/**
 * What an Up Your Arsenal unit message does. The ordinal is the game's own number, so values are
 * only ever appended.
 */

public enum UnitOperation {
    CREATE,
    UPDATE,
    DESTROY,
    GROUP, // Lists the units that move together.
    REQUEST, // A console asks to run a unit.
    HANDOFF, // The running console names its successor.
    CLAIM; // A console takes over a unit nobody runs.

    /**
     * Resolves an operation from the game's number.
     * @param id The operation word read from a unit message.
     * @return The matching operation, or null if the number is out of range.
     */

    public static UnitOperation get(int id) {
        UnitOperation[] all = values();

        // Past either end is no operation the game has.
        if (id < 0 || id >= all.length) return null;

        return all[id];
    }
}
