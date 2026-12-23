package com.openrac.hub.social.model;

/**
 * A challenge and the opposing clan's public details.
 * @param request The challenge.
 * @param opponent The other clan.
 */

public record ClanMatch(ClanChallenge request, PublicClan opponent) {}
