package com.openrac.api.model.message.moderation;

import com.openrac.api.model.message.MessageResponse;

/**
 * One ban.
 * @param id Its number, which an appeal names.
 * @param scope The server registration it covers, empty for the whole network.
 * @param target What it matches: account, player_key, ip, ip_prefix or device.
 * @param value The account, key, address or device. Addresses and devices are masked unless revealed.
 * @param actor The operator's account.
 * @param reason Why.
 * @param issuedAt When it started.
 * @param permanent Whether it never ends by itself.
 * @param expiresAt When it ends, absent for a permanent one.
 * @param revokedAt When it was lifted, absent while it stands.
 */

public record BanResponse(String id, String scope, String target, String value, long actor, String reason, String issuedAt, boolean permanent,
                          String expiresAt, String revokedAt) implements MessageResponse {}
