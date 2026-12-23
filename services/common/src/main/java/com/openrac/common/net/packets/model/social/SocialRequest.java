package com.openrac.common.net.packets.model.social;

/**
 * What the API asks of the hub's social homes.
 * @param operation What to do.
 * @param id The clan or account it is about.
 * @param revision The exact revision the operator reviewed, for a write.
 * @param member The member to remove.
 * @param offset Where a page starts.
 * @param limit How many entries a page holds.
 */

public record SocialRequest(SocialOperation operation, long id, long revision, long member, int offset, int limit) {}
