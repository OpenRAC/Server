package com.openrac.server.game.room;

import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;

import java.util.List;

/**
 * What a party's host has published so far: the settings, who holds each slot and the players in
 * them.
 */

public abstract class RoomState {
    protected final Party party;
    protected final SeatTable seats;
    protected final PlayerObjects players;

    final SharedSettings settings;
    final RelayLog log;

    /**
     * Starts with every slot empty.
     * @param party The party.
     * @param settings The game's empty settings.
     */

    RoomState(Party party, SharedSettings settings) {
        this.party = party;
        this.settings = settings;

        seats = new SeatTable(party);
        log = new RelayLog(party);
        players = new PlayerObjects(seats, settings, log);
    }

    /**
     * Lists the seated players with their local index, slot and team.
     * @return The seats in slot order.
     */

    public List<Party.Seat> getSeats() {
        return seats.getSeats();
    }

    /**
     * Finds the team a console's players share.
     * @param member The member.
     * @return The team, or -1 when its players are not all on one team.
     */

    public int getTeam(Session member) {
        return seats.getTeam(member);
    }

    /**
     * @return The map the settings name, or 0 without settings.
     */

    public int getMap() {
        return settings.getMap();
    }

    /**
     * @return The mode's number.
     */

    public int getMode() {
        return settings.getMode();
    }

    /**
     * @return The rules word a result is signed with.
     */

    public int getRules() {
        return settings.getRules();
    }

    /**
     * @return The score that ends the match in the game's own unit, 0 for none.
     */

    public int getLimit() {
        return settings.getLimit();
    }

    /**
     * Zero disables markers while settings are absent or everybody plays alone.
     * @return The map for ping markers, or zero.
     */

    public int getPingMap() {
        return settings.isIndividual() ? 0 : settings.getMap();
    }

    /**
     * @return Whether the match is played without teams.
     */

    public boolean isIndividual() {
        return settings.isIndividual();
    }
}
