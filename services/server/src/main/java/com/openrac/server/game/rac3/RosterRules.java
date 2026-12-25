package com.openrac.server.game.rac3;

import com.openrac.server.game.party.Party;
import com.openrac.server.game.room.GameMessage;
import com.openrac.server.game.room.SeatTable;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.Rac3Constants;

/**
 * Checks a roster the host publishes against the clients the party actually holds.
 * @param party The party whose members count.
 * @param seats The seats, for the number of slots.
 */

record RosterRules(Party party, SeatTable seats) {

    /**
     * Checks every entry of a roster.
     * @param message The decoded roster.
     * @return Whether every entry names a present client.
     */

    boolean isCurrent(GameMessage message) {
        int width = message.getByte(1);
        int rows = message.getByte(2);

        // The width must match the party, or eight for a short party.
        if (width != seats.getSize() && (width != Rac3Constants.RETAIL_CLIENTS || seats.getSize() >= Rac3Constants.RETAIL_CLIENTS)) return false;

        int sessions = Rac3Constants.ROSTER_HEADER_BYTES + rows * Rac3Constants.ROSTER_ROW_BYTES;

        for (int row = 0; row < rows; row++) {
            int entry = message.getByte(Rac3Constants.ROSTER_HEADER_BYTES + row * Rac3Constants.ROSTER_ROW_BYTES);
            Session member = findClient(entry & 127);

            // Every entry names a present client and one of its real players.
            if (member == null || entry >> 7 >= member.getPlayers()) return false;
            // Appended session ids must belong to the named clients.
            if (message.getSize() > sessions && message.getInt(sessions + Rac3Constants.ROSTER_SESSION_BYTES * row) != member.getId()) return false;
        }

        return true;
    }

    /**
     * Finds the present member behind a client index.
     * @param client The client index.
     * @return The member, or null when nobody present holds it.
     */

    private Session findClient(int client) {
        for (Session member : party.getMembers())
            // A member who is away cannot act as a client.
            if (party.getSlot(member) == client && !member.isAway()) return member;

        return null;
    }
}
