package com.openrac.common.model.results;

/**
 * The immutable starting identity of a local or guest seat.
 * @param slot The game slot, unique in the match.
 * @param client The console it plays on.
 * @param local Its place on that console: 0, or 1 for a split-screen guest.
 * @param team Its team, or -1 in an individual match.
 * @param account Its hub account, 0 for a guest.
 * @param root Its player key, all zeros for a guest.
 */

public record Seat(int slot, int client, int local, int team, long account, String root) {
    /**
     * @return The team or individual slot used to determine a winner.
     */

    public int getSide() {
        return team < 0 ? slot : team;
    }
}
