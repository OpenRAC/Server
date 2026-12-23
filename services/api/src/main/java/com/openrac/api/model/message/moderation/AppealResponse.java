package com.openrac.api.model.message.moderation;

/**
 * One appeal.
 * @param id Its number.
 * @param ban The ban or mute it contests.
 * @param actor Who filed it.
 * @param message The player's words.
 * @param issuedAt When.
 * @param decision ACCEPT or DENY with the reason, empty while it waits.
 */

public record AppealResponse(String id, String ban, long actor, String message, String issuedAt, String decision) {}
