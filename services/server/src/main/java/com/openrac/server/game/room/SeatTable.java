package com.openrac.server.game.room;

import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.MessageConstants;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Who holds each of the game's slots, on which team, and the player object in it. Session identity
 * survives a roster reorder and prevents reuse of a departed client's objects.
 */

public final class SeatTable {

    private final Party party;

    private final Session[] holders; // The console behind each slot, null for an empty one.
    private final int[] teams;
    private final int[] players; // The player object in each slot, 0 before it is created.

    /**
     * Creates a table with every slot empty.
     * @param party The party the slots belong to.
     */

    SeatTable(Party party) {
        this.party = party;
        holders = new Session[party.getSize()];
        teams = new int[holders.length];
        players = new int[holders.length];

        Arrays.fill(teams, MessageConstants.NO_TEAM);
    }

    /**
     * Empties every slot a departed member held.
     * @param member The member who left.
     */

    void removeMember(Session member) {
        for (int slot = 0; slot < holders.length; slot++) {
            // Only the slots of the departed member are cleared.
            if (holders[slot] != member) continue;

            holders[slot] = null;
            teams[slot] = MessageConstants.NO_TEAM;
            players[slot] = 0;
        }
    }

    /**
     * Empties every slot, once the host has released its settings.
     */

    void removeEveryone() {
        Arrays.fill(holders, null);
        Arrays.fill(teams, MessageConstants.NO_TEAM);
    }

    /**
     * Forgets the player objects of the last match, keeping the slots.
     */

    void forgetPlayers() {
        Arrays.fill(players, 0);
    }

    /**
     * Moves one slot to a console and a team.
     * @param slot The slot.
     * @param holder The console, or null to empty it.
     * @param team The team, or -1 for none.
     * @return Whether anything changed.
     */

    private boolean assign(int slot, Session holder, int team) {
        // An unchanged seat needs no update.
        if (holders[slot] == holder && teams[slot] == team) return false;

        // A new occupant does not inherit the old player's object.
        if (holders[slot] != holder) players[slot] = 0;

        holders[slot] = holder;
        teams[slot] = team;

        return true;
    }

    /**
     * Moves every slot to where the plan puts it.
     * @param plan The checked plan.
     * @return Whether any slot changed.
     */

    boolean apply(SeatPlan plan) {
        boolean changed = false;

        for (int slot = 0; slot < getSize(); slot++) {
            Session holder = plan.holders()[slot];
            int team = plan.teams()[slot];

            // The log only lists the seats that moved.
            if (!assign(slot, holder, team)) continue;

            changed = true;
            Log.debug("Roster party=" + party.getCode() + " session=" + (holder == null ? 0 : holder.getId()) + " slot=" + slot + " team=" + team + ".");
        }

        return changed;
    }

    /**
     * Puts a new player object in a slot.
     * @param slot The slot.
     * @param id The object id.
     */

    void addPlayer(int slot, int id) {
        players[slot] = id;
    }

    /**
     * Takes a player object out of the slot its own console holds.
     * @param id The object id.
     * @param sender The console releasing it.
     * @return The slot it was in, or -1 when the console holds no such player.
     */

    int removePlayer(int id, Session sender) {
        for (int slot = 0; slot < holders.length; slot++) {
            // A player is released only by the console holding its slot.
            if (players[slot] != id || holders[slot] != sender) continue;

            players[slot] = 0;
            return slot;
        }

        return -1;
    }

    /**
     * @return How many slots the game has.
     */

    public int getSize() {
        return holders.length;
    }

    /**
     * @param slot The slot.
     * @return The console holding it, or null.
     */

    public Session getHolder(int slot) {
        return holders[slot];
    }

    /**
     * @param slot The slot.
     * @return Its player object's id, or 0 before the player is created.
     */

    public int getPlayer(int slot) {
        return players[slot];
    }

    /**
     * Finds the team a console's players share.
     * @param member The member.
     * @return The team, or -1 when its players are not all on one team.
     */

    int getTeam(Session member) {
        int count = 0;
        int team = MessageConstants.NO_TEAM;

        for (int slot = 0; slot < holders.length; slot++) {
            // Only the member's own slots count.
            if (holders[slot] != member) continue;

            // A console shares a team only when all its seats agree.
            if (teams[slot] < 0 || team != MessageConstants.NO_TEAM && team != teams[slot]) return MessageConstants.NO_TEAM;

            team = teams[slot];
            count++;
        }

        // Every player of the console must be seated.
        return count == member.getPlayers() ? team : MessageConstants.NO_TEAM;
    }

    /**
     * Lists the seated players with their local index, slot and team.
     * @return The seats in slot order.
     */

    List<Party.Seat> getSeats() {
        List<Party.Seat> seats = new ArrayList<>();
        // Players each client has seated so far.
        int[] seated = new int[holders.length];

        for (int slot = 0; slot < holders.length; slot++) {
            Session member = holders[slot];

            // An empty slot has no seat.
            if (member != null) seats.add(new Party.Seat(member.getId(), seated[party.getSlot(member)]++, slot, teams[slot]));
        }

        return List.copyOf(seats);
    }

    /**
     * @param id An object id.
     * @return Whether some slot already holds that player.
     */

    public boolean hasPlayer(int id) {
        for (int player : players)
            // A player id belongs to one slot.
            if (player == id) return true;

        return false;
    }

    /**
     * Tells whether a member holds the slot of one of its players. The ordinal counts the member's
     * own slots from zero.
     * @param member The member.
     * @param ordinal Which of the member's players.
     * @return Whether the member has that player.
     */

    public boolean hasSeat(Session member, int ordinal) {
        for (Session holder : holders)
            // Counting down finds the sender's n-th slot.
            if (holder == member && ordinal-- == 0) return true;

        return false;
    }
}
