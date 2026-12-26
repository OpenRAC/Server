package com.openrac.server.game.party;

/**
 * Why a member was removed, as the operational log names it. A reason never holds what a player or
 * an operator typed.
 */

public enum KickReason {
    HOST, HOST_IDLE, HOST_AWAY, MODERATOR, PANEL, INTEGRITY_MISMATCH, INTEGRITY_MISSING, BOT
}
