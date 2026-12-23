package com.openrac.api.model.message.web;

/**
 * An appeal as its author reads it.
 * @param id The appeal.
 * @param ban The ban or mute it is about.
 * @param actor The author's account.
 * @param message The author's words.
 * @param issuedAt When it was sent.
 * @param decision The staff decision, empty while it waits.
 */

public record WebAppealResponse(String id, String ban, long actor, String message, String issuedAt, String decision) {}
