package com.openrac.api.model.message.web;

/**
 * A ban or mute as its target reads it, without who issued it.
 * @param id The sanction.
 * @param kind "ban" or "mute".
 * @param scope The server scope, empty for every server.
 * @param reason The stated reason.
 * @param issuedAt When it was issued.
 * @param chat Whether it silences chat.
 * @param voice Whether it silences voice.
 * @param active Whether it applies now.
 * @param expiresAt When it ends, or null for never.
 * @param appeal The player's appeal, or null.
 */

public record WebSanctionResponse(String id, String kind, String scope, String reason, String issuedAt, boolean chat, boolean voice,
                                  boolean active, String expiresAt, WebAppealResponse appeal) {}
