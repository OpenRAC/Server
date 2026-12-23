package com.openrac.common.database.moderation;

/**
 * One ban.
 * @param id Its public number.
 * @param target What it matches: ACCOUNT, PLAYER_KEY, IP, IP_PREFIX or DEVICE.
 * @param subject The account, key, address or device.
 * @param reason Why, in the operator's words.
 * @param actor The operator's account.
 * @param issued When it started, in milliseconds since 1970.
 * @param expires When it ends, or Long.MAX_VALUE for never.
 * @param revoked When it was lifted, or null.
 * @param scope The server registration it covers, empty for the whole network.
 */

public record BanRow(String id, String target, String subject, String reason, long actor, long issued, long expires, Long revoked, String scope) {}
