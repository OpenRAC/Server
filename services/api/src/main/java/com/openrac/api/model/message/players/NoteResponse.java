package com.openrac.api.model.message.players;

/**
 * A staff note about a player.
 * @param actor The operator who wrote it.
 * @param time When.
 * @param note The text.
 */

public record NoteResponse(long actor, String time, String note) {}
