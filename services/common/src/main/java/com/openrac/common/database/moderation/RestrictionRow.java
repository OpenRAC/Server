package com.openrac.common.database.moderation;

/**
 * One ban or mute that still counts, as the hub hands it to every region.
 * @param subject Whom it hits: the kind, a colon and the account, key, address or device.
 * @param expires When it ends, in milliseconds since 1970, or Long.MAX_VALUE for never.
 * @param ban Whether it keeps the player out.
 * @param chat Whether it covers text.
 * @param voice Whether it covers voice.
 * @param scope The server registration it covers, empty for the whole network.
 * @param actor The operator's account.
 * @param reason Why, in the operator's words.
 */

public record RestrictionRow(String subject, long expires, boolean ban, boolean chat, boolean voice, String scope, long actor, String reason) {}
