package com.openrac.server.game.party;

import com.openrac.common.system.constants.CustomMapConstants;
import com.openrac.server.game.maps.CustomMap;
import com.openrac.server.game.session.Session;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The custom map a party plays, if any, and how far each member is with it. Both outlive a change
 * of host and a dropped member's return. Changes hold the membership lock; the map itself is read
 * without it.
 */

public final class PartyMap {
    private static final AtomicInteger ids = new AtomicInteger();

    private final int id = ids.incrementAndGet();
    private final Map<Session, Integer> states = new HashMap<>();

    private volatile CustomMap map; // Null for a map of the disc.

    /**
     * Notes how far a member is.
     * @param member The member.
     * @param state Its state.
     * @return Whether that is news for the others.
     */

    public boolean update(Session member, int state) {
        Integer before = states.put(member, state);

        return (before == null ? 0 : before) != state;
    }

    /**
     * Forgets a member that left.
     * @param member The member.
     */

    public void forget(Session member) {
        states.remove(member);
    }

    /**
     * @param level The map number of a settings object.
     * @return Whether the settings fit the party's map: a custom map plays in its base map's place.
     */

    public boolean fits(int level) {
        CustomMap current = map;

        return current == null || current.header().base() == level;
    }

    /**
     * @return Whether the party plays a custom map.
     */

    public boolean isCustom() {
        return map != null;
    }

    /**
     * @return The party's number on the wire, one for each party while the server runs.
     */

    public int getId() {
        return id;
    }

    /**
     * @return The custom map, or null.
     */

    public CustomMap getMap() {
        return map;
    }

    /**
     * @return The custom map's number, or 0 for a map of the disc.
     */

    public int getNumber() {
        CustomMap current = map;

        return current == null ? CustomMapConstants.NO_MAP : current.number();
    }

    /**
     * @param member A member.
     * @return How far it is, 0 until it says so.
     */

    public int getState(Session member) {
        return states.getOrDefault(member, 0);
    }

    /**
     * @param map The custom map, which the party keeps until it ends.
     */

    public void setMap(CustomMap map) {
        this.map = map;
    }
}
