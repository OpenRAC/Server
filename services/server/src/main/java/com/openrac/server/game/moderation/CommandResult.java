package com.openrac.server.game.moderation;

/**
 * What became of a request from the game's admin menu.
 */

public enum CommandResult {
    ACCEPTED, REFUSED, PENDING; // Pending: the hub decides, and the answer follows.

    /**
     * @param accepted Whether the server carried it out.
     * @return The result.
     */

    public static CommandResult of(boolean accepted) {
        return accepted ? ACCEPTED : REFUSED;
    }
}
