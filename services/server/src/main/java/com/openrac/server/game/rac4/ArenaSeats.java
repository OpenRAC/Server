package com.openrac.server.game.rac4;

import com.openrac.server.game.party.Party;
import com.openrac.server.game.rac4.layout.SeatRow;
import com.openrac.server.game.room.GameMessage;
import com.openrac.server.game.room.SeatPlan;
import com.openrac.server.game.room.SeatTable;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.MessageConstants;
import com.openrac.server.system.constants.Rac4Constants;

import java.util.Arrays;

/** Reads the seats out of Deadlocked's settings. */

final class ArenaSeats {
    private ArenaSeats() {}

    /**
     * Reads the seats of a settings object and its second half.
     * @param message The settings.
     * @param wide The half with the slots past the tenth, or null.
     * @param party The party, for its members.
     * @param seats The seats as they stand.
     * @param locked Whether a match runs, which keeps present members in their slots.
     * @param individual Whether everybody plays alone.
     * @return The plan, or null when a seat breaks the rules.
     */

    static SeatPlan read(GameMessage message, GameMessage wide, Party party, SeatTable seats, boolean locked, boolean individual) {
        int size = seats.getSize();
        Session[] holders = new Session[size];
        int[] teams = new int[size];
        // Players each client has seated so far.
        int[] seated = new int[size];

        Arrays.fill(teams, MessageConstants.NO_TEAM);

        // Only the other half has slots past the tenth.
        for (int slot = 0; slot < (wide == null ? Rac4Constants.OWN_SLOTS : MessageConstants.MAX_CLIENTS); slot++) {
            SeatRow row = SeatRow.of(message, wide, slot);
            int client = row.getClient();

            // An unset seat has no client.
            if (client == MessageConstants.UNSET_BYTE) continue;

            // A small party has fewer slots than the layout.
            if (slot >= size) return null;

            Session member = party.getMembers().stream().filter(each -> party.getSlot(each) == client).findFirst().orElse(null);
            Session holder = seats.getHolder(slot);

            // An inherited snapshot may still name the host that left.
            if (member == null) {
                // A running match keeps the slots of its present members.
                if (locked && holder != null) return null;

                continue;
            }

            // A client fills only its own players' seats.
            if (++seated[client] > member.getPlayers() || locked && holder != null && holder != member) return null;

            holders[slot] = member;

            // Alone nobody shares a side, and only then teams go past ten.
            if (!individual && row.getTeam() < Rac4Constants.TEAMS) teams[slot] = row.getTeam();
        }

        return new SeatPlan(holders, teams, individual);
    }
}
