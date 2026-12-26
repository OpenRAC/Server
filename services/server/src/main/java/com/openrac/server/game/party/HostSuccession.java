package com.openrac.server.game.party;

import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.PartyConstants;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Who hosts a party next: the members its host named, or any member of a game that can hand the
 * role over. Everything here is only touched under the membership lock.
 */

public final class HostSuccession {
    private final Party party;

    private final Set<Integer> declined = new HashSet<>(); // Members that could not take over.
    private List<Integer> successors = List.of();

    /**
     * @param party The party whose next host this finds.
     */

    HostSuccession(Party party) {
        this.party = party;
    }

    /**
     * Keeps a member that could not take over from being asked again.
     * @param session The session that declined.
     */

    public void decline(Session session) {
        declined.add(session.getId());
    }

    /**
     * @param id A session id the host named.
     * @return The member with that id, or null when it left or cannot host.
     */

    private Session find(int id) {
        for (Session member : party.getMembers()) if (member.getId() == id && canHost(member)) return member;

        return null;
    }

    /**
     * Finds who hosts next: the host's first choice still here, else the lowest slot.
     * @return The session, or null when nobody can, as with a host that named nobody.
     */

    public Session getNext() {
        for (int id : successors) {
            Session named = find(id);

            // The host's own choice wins while it can host.
            if (named != null) return named;
        }

        // Only some games can hand the host role over.
        if (!PartyConstants.electsHost(party.getFamily())) return null;

        Session next = null;

        for (Session member : party.getMembers()) {
            // Every game picks the same one: the lowest slot.
            if (canHost(member) && !party.isJoining(member) && (next == null || party.getSlot(member) < party.getSlot(next))) next = member;
        }

        return next;
    }

    /**
     * @return Whether the party waits for a host that dropped.
     */

    public boolean isPending() {
        return party.getHost().isAway();
    }

    /**
     * @param member A member.
     * @return Whether it could host: neither the host itself, nor a bot, nor away, nor one that declined.
     */

    private boolean canHost(Session member) {
        return !party.isHost(member) && !member.getClient().isBot() && !member.isAway() && !declined.contains(member.getId());
    }

    /**
     * Takes the host's word on who follows it.
     * @param ids Session ids, the first choice first.
     */

    public void setSuccessors(List<Integer> ids) {
        successors = ids;
    }
}
