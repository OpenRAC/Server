package com.openrac.server.game.rac3.layout;

import com.openrac.server.game.room.GameMessage;
import com.openrac.server.system.constants.Rac3Constants;
import com.openrac.server.system.constants.MessageConstants;

/**
 * Checks the host's room state, which lists each client once with its player entries.
 */

final class RosterLayout {
    private RosterLayout() {}

    /**
     * Checks the header and every row.
     * @param message The message.
     * @param width The number of client slots in the party.
     * @return Whether the roster is well formed.
     */

    static boolean isValid(GameMessage message, int width) {
        // The three header bytes come before anything can be read.
        if (message.getSize() < Rac3Constants.ROSTER_HEADER_BYTES) return false;

        int slots = message.getByte(1);
        int rows = message.getByte(2);

        // The header names the roster's width and its entry count.
        if (message.getByte(0) != 1 || slots < 1 || slots > MessageConstants.MAX_CLIENTS || rows > slots || rows > width) return false;

        int plainSize = Rac3Constants.ROSTER_HEADER_BYTES + Rac3Constants.ROSTER_ROW_BYTES * rows;

        // Entries are 30 bytes, and may append eight bytes each.
        if (message.getSize() != plainSize && message.getSize() != plainSize + Rac3Constants.ROSTER_SESSION_BYTES * rows) return false;

        return hasDistinctPlayers(message, rows, Math.min(slots, width));
    }

    /**
     * Checks that each console names its first player, and at most one more.
     * @param message The message.
     * @param rows How many entries it has.
     * @param clients The client slots an entry may name.
     * @return Whether every entry is sane and appears once.
     */

    private static boolean hasDistinctPlayers(GameMessage message, int rows, int clients) {
        // Clients that named a first and a second player, as bits.
        int[] seen = new int[2];

        for (int row = 0; row < rows; row++) {
            int offset = Rac3Constants.ROSTER_HEADER_BYTES + Rac3Constants.ROSTER_ROW_BYTES * row;
            int client = message.getByte(offset) & 127;
            int player = message.getByte(offset) >> 7;

            // Each client and player pair appears once with sane values.
            if (client >= clients || (seen[player] & 1 << client) != 0 || !isRow(message, offset)) return false;

            seen[player] |= 1 << client;
        }

        // A second player needs its console's first player.
        return (seen[1] & ~seen[0]) == 0;
    }

    /**
     * @param message The message.
     * @param offset Where the entry starts.
     * @return Whether its ready flag, team, skin and names are in range.
     */

    private static boolean isRow(GameMessage message, int offset) {
        return message.getByte(offset + 1) <= 1 && message.getShort(offset + 2) < MessageConstants.MAX_CLIENTS
                && message.getShort(offset + 4) < MessageConstants.SKINS && message.isTerminated(offset + 6, Rac3Constants.CLAN_TAG_BYTES)
                && message.isTerminated(offset + 14, MessageConstants.NAME_BYTES);
    }
}
