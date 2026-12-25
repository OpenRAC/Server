package com.openrac.api.service.web;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.system.constants.WebDirectoryConstants;
import com.openrac.common.model.games.OnlineGame;

import java.util.Locale;

/**
 * The website's boards. A mode board counts the games of one rule set, and not every game has every
 * board.
 */

public enum Leaderboard {
    OVERALL(WebDirectoryConstants.EVERY_MODE, WebDirectoryConstants.EVERY_MODE), SIEGE(0, WebDirectoryConstants.NO_MODE), CTF(1, 1), DEATHMATCH(2, 2),
    CONQUEST(WebDirectoryConstants.NO_MODE, 0), KING_OF_THE_HILL(WebDirectoryConstants.NO_MODE, 3), JUGGERNAUT(WebDirectoryConstants.NO_MODE, 4),
    CLANS(WebDirectoryConstants.EVERY_MODE, WebDirectoryConstants.EVERY_MODE); // Adds up its members' overall totals.

    private final int arsenal;
    private final int deadlocked;

    /**
     * @param arsenal The mode it counts, as Up Your Arsenal numbers its rule sets.
     * @param deadlocked The mode it counts, as Deadlocked does.
     */

    Leaderboard(int arsenal, int deadlocked) {
        this.arsenal = arsenal;
        this.deadlocked = deadlocked;
    }

    /**
     * @param label The lowercase name in a path.
     * @param game The game whose board it is.
     * @return The board.
     */

    public static Leaderboard parse(String label, OnlineGame game) {
        for (Leaderboard board : values()) {
            // Paths spell the boards in lowercase only.
            if (board.name().toLowerCase(Locale.ROOT).equals(label) && board.getMode(game) != WebDirectoryConstants.NO_MODE) return board;
        }

        throw ApiException.invalid();
    }

    /**
     * @param game A game.
     * @return The mode it counts there, -1 for every mode, or -2 when the game has no such board.
     */

    int getMode(OnlineGame game) {
        return switch (game) {
            case UP_YOUR_ARSENAL -> arsenal;
            case DEADLOCKED -> deadlocked;
        };
    }
}
