package com.openrac.server.game.rac4.layout;

import com.openrac.server.game.room.GameMessage;
import com.openrac.server.system.constants.MessageConstants;
import com.openrac.server.system.constants.Rac4Constants;

/**
 * One slot's columns in the half of the settings that holds it.
 * @param message The half.
 * @param wide Whether it is the one with the slots past ten.
 * @param row The slot's place in it.
 */

public record SeatRow(GameMessage message, boolean wide, int row) {
    /**
     * Finds a slot's row in the half that carries it.
     * @param settings The settings.
     * @param wide The half with the slots past ten.
     * @param slot The slot.
     * @return Its row.
     */

    public static SeatRow of(GameMessage settings, GameMessage wide, int slot) {
        // The game's own layout ends after ten slots.
        if (slot < Rac4Constants.OWN_SLOTS) return new SeatRow(settings, false, slot);

        return new SeatRow(wide, true, slot - Rac4Constants.OWN_SLOTS);
    }

    /**
     * @param message One half of the settings.
     * @param wide Whether it is the one with the slots past ten.
     * @param width The number of client slots in the party.
     * @return Whether every row of it is in range.
     */

    static boolean areValid(GameMessage message, boolean wide, int width) {
        for (int row = 0; row < (wide ? Rac4Constants.WIDE_ROWS : Rac4Constants.OWN_SLOTS); row++)
            // One bad row could make a game read past its tables.
            if (!new SeatRow(message, wide, row).isValid(width)) return false;

        return true;
    }

    /**
     * @param own Where the column starts in the game's own layout.
     * @param past Where it starts in the other half.
     * @return The slot's byte in it.
     */

    private int read(int own, int past) {
        return message.getByte((wide ? past : own) + row);
    }

    /**
     * @return The client in the slot, or 255 for none.
     */

    public int getClient() {
        return read(Rac4Constants.SETTINGS_CLIENTS_OFFSET, Rac4Constants.WIDE_CLIENTS_OFFSET);
    }

    /**
     * @return The team the slot is on, or 255 for none.
     */

    public int getTeam() {
        return read(Rac4Constants.SETTINGS_TEAMS_OFFSET, Rac4Constants.WIDE_TEAMS_OFFSET);
    }

    /**
     * @return How far its console has come.
     */

    public int getState() {
        return read(Rac4Constants.SETTINGS_STATES_OFFSET, Rac4Constants.WIDE_STATES_OFFSET);
    }

    /**
     * @param width The number of client slots in the party.
     * @return Whether its client, team, skin, state and names are in range.
     */

    private boolean isValid(int width) {
        int skin = read(Rac4Constants.SETTINGS_SKINS_OFFSET, Rac4Constants.WIDE_SKINS_OFFSET);
        int name = (wide ? Rac4Constants.WIDE_NAMES_OFFSET : Rac4Constants.SETTINGS_NAMES_OFFSET) + MessageConstants.NAME_BYTES * row;
        int clan = (wide ? Rac4Constants.WIDE_CLANS_OFFSET : Rac4Constants.SETTINGS_CLANS_OFFSET) + Rac4Constants.CLAN_FIELD_BYTES * row;

        // Alone, each player's team has the number of a slot.
        return isUnsetOrBelow(getClient(), width) && isUnsetOrBelow(getTeam(), width) && isUnsetOrBelow(skin, MessageConstants.SKINS)
                && getState() <= Rac4Constants.MAX_SEAT_STATE && message.isTerminated(name, MessageConstants.NAME_BYTES)
                && message.isTerminated(clan, Rac4Constants.CLAN_FIELD_BYTES);
    }

    /**
     * @param value A byte of the row.
     * @param end The first number past the range.
     * @return Whether it is in range, or the game's 255 for none.
     */

    private static boolean isUnsetOrBelow(int value, int end) {
        return value == MessageConstants.UNSET_BYTE || value < end;
    }
}
