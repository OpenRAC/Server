package com.openrac.common.database.moderation;

/**
 * One appeal against a ban or a mute.
 * @param id Its public number.
 * @param sanction The ban or mute it contests.
 * @param actor Who filed it: the player, or an operator for one who cannot sign in.
 * @param issued When, in milliseconds since 1970.
 * @param message The player's words.
 * @param decision ACCEPT or DENY with the reason, or null while it waits.
 */

public record AppealRow(String id, String sanction, long actor, long issued, String message, String decision) {}
