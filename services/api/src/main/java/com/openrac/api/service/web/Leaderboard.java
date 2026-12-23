package com.openrac.api.service.web;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.system.constants.WebDirectoryConstants;

import java.util.Locale;

/**
 * The website's boards. A mode board counts the games of one rule set.
 */

public enum Leaderboard {
    OVERALL(WebDirectoryConstants.EVERY_MODE), SIEGE(0), CTF(1), DEATHMATCH(2),
    CLANS(WebDirectoryConstants.EVERY_MODE); // Adds up its members' overall totals.

    private final int mode;

    /**
     * @param mode The mode it counts, as the game numbers its rule sets.
     */

    Leaderboard(int mode) {
        this.mode = mode;
    }

    /**
     * @param label The lowercase name in a path.
     * @return The board.
     */

    public static Leaderboard parse(String label) {
        for (Leaderboard board : values()) {
            // Paths spell the boards in lowercase only.
            if (board.name().toLowerCase(Locale.ROOT).equals(label)) return board;
        }

        throw ApiException.invalid();
    }

    /**
     * @return The mode it counts, or -1 for every mode.
     */

    int getMode() {
        return mode;
    }
}
