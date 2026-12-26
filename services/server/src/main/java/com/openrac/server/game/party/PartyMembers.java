package com.openrac.server.game.party;

import com.openrac.server.game.session.Session;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Who is in a party, and which stable game slot each member holds. Changes hold the membership
 * lock and the party's own. The member list, the slots and the newcomers are read from any thread
 * without either, so each is a concurrent collection; the retired slots are only read under them.
 */

final class PartyMembers {
    private final int size;

    private final List<Session> members = new CopyOnWriteArrayList<>();
    private final Map<Session, Integer> slots = new ConcurrentHashMap<>();
    private final Set<Session> joining = ConcurrentHashMap.newKeySet(); // Members not yet told who is here.
    private final Set<Integer> retired = new LinkedHashSet<>(); // Slots of leavers while a match runs, the first to go first.

    /**
     * Seats the host in the first slot.
     * @param host The session that opened the party.
     * @param size The game slots the party holds.
     */

    PartyMembers(Session host, int size) {
        this.size = size;

        members.add(host);
        slots.put(host, 0);
    }

    /**
     * Adds a newcomer, which hears nobody until {@link #admit(Session)}.
     * @param session The session joining.
     */

    void add(Session session) {
        joining.add(session);
        int slot = getFreeSlot();

        retired.remove(slot);
        slots.put(session, slot);
        members.add(session);
    }

    /**
     * Lets a newcomer that has its member list hear the others.
     * @param session The session that joined.
     */

    void admit(Session session) {
        joining.remove(session);
    }

    /**
     * Takes a member out.
     * @param session The session leaving.
     * @param retires Whether a running match keeps its slot empty.
     */

    void remove(Session session, boolean retires) {
        members.remove(session);
        joining.remove(session);

        Integer slot = slots.remove(session);

        // A running match reserves departed player slots.
        if (slot != null && retires) retired.add(slot);
    }

    /**
     * Frees the slots of those who left during the match.
     */

    void releaseSlots() {
        retired.clear();
    }

    /**
     * @param session A member.
     * @return Whether it is still waiting for its member list.
     */

    boolean isJoining(Session session) {
        return joining.contains(session);
    }

    /**
     * @return Whether any member is still waiting for its member list.
     */

    boolean hasJoining() {
        return !joining.isEmpty();
    }

    /**
     * @return The current members, host included, in the order they came.
     */

    List<Session> getAll() {
        return members;
    }

    /**
     * @param session A session.
     * @return Its slot, or -1 when it is not a member.
     */

    int getSlot(Session session) {
        return slots.getOrDefault(session, -1);
    }

    /**
     * @return The lowest slot neither held nor retired, else the one retired longest, or -1 when
     * members hold them all.
     */

    int getFreeSlot() {
        for (int slot = 0; slot < size; slot++) {
            // Held slots stay with members, retired ones with the match.
            if (slots.containsValue(slot) || retired.contains(slot)) continue;

            return slot;
        }

        // The oldest leaver's last frames are long gone.
        return retired.isEmpty() ? -1 : retired.iterator().next();
    }

    /**
     * @return The game slots the members' consoles fill.
     */

    int getPlayers() {
        int players = 0;

        for (Session member : members) players += member.getPlayers();

        return players;
    }
}
