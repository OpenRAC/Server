package com.openrac.hub.social.model;

import java.util.List;

/**
 * Membership and pending invitations visible to a clan member.
 * @param id The clan's number.
 * @param name Its name.
 * @param leader The leader's key.
 * @param members Every member.
 * @param invited Players the leader invited.
 * @param messageId The bulletin's number.
 * @param message The bulletin.
 * @param matches The leader's open challenges.
 */

public record Roster(long id, String name, String leader, List<Person> members, List<Person> invited, int messageId, String message, List<ClanMatch> matches) {}
