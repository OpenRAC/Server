package com.openrac.common.database.players;

/**
 * A staff note about a player.
 * @param account The player.
 * @param actor The operator who wrote it.
 * @param issued When, in milliseconds since 1970.
 * @param note The text.
 */

public record PlayerNoteRow(long account, long actor, long issued, String note) {}
