package com.openrac.common.database.moderation;

/**
 * One mute.
 * @param id Its public number.
 * @param account The muted player.
 * @param chat Whether it covers text.
 * @param voice Whether it covers voice.
 * @param reason Why, in the operator's words.
 * @param actor The operator's account.
 * @param issued When it started, in milliseconds since 1970.
 * @param expires When it ends, or Long.MAX_VALUE for never.
 * @param scope The server registration it covers, empty for the whole network.
 */

public record MuteRow(String id, long account, boolean chat, boolean voice, String reason, long actor, long issued, long expires, String scope) {}
