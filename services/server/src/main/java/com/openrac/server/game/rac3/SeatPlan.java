package com.openrac.server.game.rac3;

import com.openrac.common.net.packets.model.rac3.GameMode;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.Rac3Constants;

import java.util.Arrays;

/**
 * The seat assignment a settings object describes, checked against the clients the party holds
 * before any of it is applied. Settings + 0xD0 is the team array, and a deathmatch without +0x19D is
 * played individually.
 * @param holders The console of each slot, null for an empty one.
 * @param teams The team of each slot, -1 for none.
 * @param individual Whether every player scores alone.
 */

record SeatPlan(Session[] holders, int[] teams, boolean individual) {
    /**
     * Reads the seats of a settings object and its second half.
     * @param message The settings.
     * @param wide The half with the slots past the eighth, or null.
     * @param party The party, for its members.
     * @param seats The seats as they stand.
     * @param locked Whether a match runs, which keeps present members in their slots.
     * @return The plan, or null when a seat breaks the rules.
     */

    static SeatPlan read(Rac3Message message, Rac3Message wide, Party party, SeatTable seats, boolean locked) {
        int size = seats.getSize();
        GameMode mode = GameMode.get(message.getInt(Rac3Constants.SETTINGS_MODE_OFFSET));
        boolean individual = mode == GameMode.DEATHMATCH && message.getByte(Rac3Constants.SETTINGS_TEAMS_OFFSET) == 0;
        // Individual deathmatch has no teams.
        int teamCount = individual ? 0 : mode == GameMode.DEATHMATCH ? Rac3Constants.DEATHMATCH_TEAMS : Rac3Constants.MODE_TEAMS;

        Session[] holders = new Session[size];
        int[] teams = new int[size];
        // Players each client has seated so far.
        int[] seated = new int[size];

        Arrays.fill(teams, -1);

        for (int slot = 0; slot < Math.max(Rac3Constants.RETAIL_CLIENTS, size); slot++) {
            // Seats past the eighth live in the wide half.
            SeatRow row = SeatRow.of(message, wide, slot);
            int client = row.getClient();

            // An unset seat has no client.
            if (client == Rac3Constants.UNSET_SHORT) continue;
            // Seats must name clients and slots inside the party.
            if (client >= size || slot >= size) return null;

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
            // Seat values must stay inside the game's ranges.
            if (!row.isValid()) return null;

            holders[slot] = member;

            // A team the mode does not have counts as none.
            if (row.getTeam() < teamCount) teams[slot] = row.getTeam();
        }

        return new SeatPlan(holders, teams, individual);
    }

    /**
     * One slot's columns in the block that holds it.
     * @param message The half with the slot's block.
     * @param offset Where the block starts.
     * @param width How many slots the block has.
     * @param index The slot's place in the block.
     */

    private record SeatRow(Rac3Message message, int offset, int width, int index) {
        /**
         * Finds a slot's row in the half that carries it.
         * @param message The settings.
         * @param wide The half with the slots past the eighth.
         * @param slot The slot.
         * @return Its row.
         */

        private static SeatRow of(Rac3Message message, Rac3Message wide, int slot) {
            int retail = Rac3Constants.RETAIL_CLIENTS;

            // The retail layout ends after eight slots.
            if (slot < retail) return new SeatRow(message, Rac3Constants.SETTINGS_DATA_OFFSET, retail, slot);

            return new SeatRow(wide, Rac3Constants.WIDE_SEATS_OFFSET, Rac3Constants.MAX_CLIENTS - retail, slot - retail);
        }

        /**
         * @param column The column's start, in blocks of the row's width.
         * @return The slot's value in it.
         */

        private int read(int column) {
            return message.getShort(offset + column * width + Short.BYTES * index);
        }

        /**
         * @return The client in the slot, or 65535 for none.
         */

        private int getClient() {
            return read(Rac3Constants.SEAT_CLIENT_COLUMN);
        }

        /**
         * @return The team the slot is on.
         */

        private int getTeam() {
            return read(Rac3Constants.SEAT_TEAM_COLUMN);
        }

        /**
         * @return Whether its state, skin, team and names are in range.
         */

        private boolean isValid() {
            return read(Rac3Constants.SEAT_STATE_COLUMN) <= Rac3Constants.MAX_SEAT_STATE && read(Rac3Constants.SEAT_SKIN_COLUMN) < Rac3Constants.SKINS
                    && getTeam() < Rac3Constants.MAX_CLIENTS && message.isTerminated(offset + Rac3Constants.NAME_BYTES * index, Rac3Constants.NAME_BYTES)
                    && message.isTerminated(offset + Rac3Constants.SEAT_TAG_COLUMN * width + Rac3Constants.SEAT_TAG_BYTES * index, Rac3Constants.CLAN_TAG_BYTES);
        }
    }
}
