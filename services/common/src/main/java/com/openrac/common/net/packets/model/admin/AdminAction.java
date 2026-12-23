package com.openrac.common.net.packets.model.admin;

/**
 * What the hub can forward to a participating server.
 */

public enum AdminAction {
    KICK, // Remove a session.
    CLOSE, // End a room.
    NOTICE, // Show a line to players.
    DRAIN, // Refuse new rooms, or take them again.
    POLICY, // Replace the settings and rules.
    GAME_RESULT, // Answer an action submitted from a game.
    TRUST // Replace the trust scores.
}
