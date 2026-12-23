package com.openrac.hub.social.model;

/**
 * One challenge shared by the two current clan leaders. Both stored homes hold it.
 * @param id A ticket the game can keep, unique between the two.
 * @param from The challenging clan.
 * @param to The challenged clan.
 * @param accepted Whether the other leader agreed.
 * @param expires When it is forgotten.
 */

public record ClanChallenge(int id, long from, long to, boolean accepted, long expires) {
    /**
     * @return The same challenge, agreed.
     */

    public ClanChallenge accept() {
        return new ClanChallenge(id, from, to, true, expires);
    }
}
