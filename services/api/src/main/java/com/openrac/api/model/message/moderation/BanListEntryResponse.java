package com.openrac.api.model.message.moderation;

import com.openrac.common.moderation.BanList;

/**
 * One decision of a ban list, and whether it applies here.
 * @param account The player's public key.
 * @param action What the publisher decided.
 * @param reason Why, in the publisher's words.
 * @param startsAt When it starts.
 * @param duration How long it lasts, in seconds.
 * @param expiresAt When it ends here, never later than its list.
 * @param appeal Where the player can object.
 * @param revoked Whether the publisher took it back.
 * @param exempt Whether this network exempts the player.
 * @param active Whether it applies now.
 */

public record BanListEntryResponse(String account, BanList.Action action, String reason, String startsAt, long duration, String expiresAt,
                                   String appeal, boolean revoked, boolean exempt, boolean active) {}
