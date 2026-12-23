package com.openrac.common.database.web;

/**
 * A player's appeal against a ban or mute.
 * @param id The appeal's id.
 * @param sanctionId The ban or mute it is about.
 * @param accountId The player who wrote it.
 * @param issued When it was sent, in milliseconds.
 * @param message The player's words.
 * @param decision The staff decision, empty while it waits.
 */

public record WebAppealRow(String id, String sanctionId, long accountId, long issued, String message, String decision) {}
