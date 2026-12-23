package com.openrac.hub.social.model;

import com.openrac.hub.system.constants.ClanConstants;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Private clan membership and the latest bulletin. Every member's stored home holds a copy.
 * @param id The founder's account number, whoever leads it now.
 * @param name Its name.
 * @param leader The leader's key.
 * @param members Every member's key, in order of joining.
 * @param messageId How many bulletins there were.
 * @param message The current bulletin.
 * @param revision Changes with every publication, so an operator's stale click is noticed.
 */

public record Clan(long id, String name, String leader, List<String> members, int messageId, String message, long revision) {
    /**
     * Older stored rosters share the reserved initial revision.
     */

    public Clan {
        if (revision == 0) revision = ClanConstants.FIRST_REVISION;
    }

    /**
     * Gives every publication a distinct JSON-safe revision across leadership changes.
     * @param id The founder's account number.
     * @param name Its name.
     * @param leader The leader's key.
     * @param members Every member's key.
     * @param messageId How many bulletins there were.
     * @param message The current bulletin.
     */

    public Clan(long id, String name, String leader, List<String> members, int messageId, String message) {
        this(id, name, leader, members, messageId, message, ThreadLocalRandom.current().nextLong(ClanConstants.FIRST_REVISION + 1, ClanConstants.MAX_REVISION));
    }

    /**
     * @param leader The leader from now on.
     * @param members The members from now on.
     * @return The next publication.
     */

    public Clan withMembers(String leader, List<String> members) {
        return new Clan(id, name, leader, members, messageId, message);
    }

    /**
     * @param message The new bulletin.
     * @return The next publication.
     */

    public Clan withMessage(String message) {
        return new Clan(id, name, leader, members, Math.incrementExact(messageId), message);
    }

    /**
     * @param root An identity.
     * @return Whether it leads the clan.
     */

    public boolean isLeader(String root) {
        return leader.equals(root);
    }
}
