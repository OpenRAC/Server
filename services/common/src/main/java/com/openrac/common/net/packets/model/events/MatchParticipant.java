package com.openrac.common.net.packets.model.events;

/**
 * One occupant at any point during a match.
 * @param account Its hub account, zero for a guest.
 * @param name The name it played under.
 */

public record MatchParticipant(long account, String name) {}
