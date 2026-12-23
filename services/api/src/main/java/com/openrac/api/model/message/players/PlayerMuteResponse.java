package com.openrac.api.model.message.players;

/**
 * One of a player's mutes.
 * @param actor The operator's account.
 * @param expiresAt When it ends.
 * @param chat Whether it covers text.
 * @param voice Whether it covers voice.
 * @param reason Why.
 */

public record PlayerMuteResponse(long actor, String expiresAt, boolean chat, boolean voice, String reason) {}
