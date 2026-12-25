package com.openrac.server.game.rac4.layout;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.server.game.room.GameMessage;
import com.openrac.server.system.constants.MessageConstants;
import com.openrac.server.system.constants.Rac4Constants;

/** Checks the settings object the whole room shares, and the half with its slots past ten. */

public final class SettingsLayout {
    private SettingsLayout() {}

    /**
     * Checks a settings object. Its id keeps naming the host that made it, whoever publishes it now.
     * @param message The message.
     * @param width The number of client slots in the party.
     * @return Whether it is one with a map, a mode and seats in range.
     */

    public static boolean isValid(GameMessage message, int width) {
        // The game's record has one size.
        if (message.getSize() != Rac4Constants.SETTINGS_OBJECT_BYTES) return false;

        int creator = message.getNetworkInt(MessageConstants.OBJECT_CREATOR_OFFSET);
        int owner = message.getNetworkInt(MessageConstants.OBJECT_OWNER_OFFSET);

        // It is told from a player by its class.
        if (message.getNetworkInt(MessageConstants.OBJECT_CLASS_OFFSET) != 1 || creator < 0 || creator >= width
                || message.getNetworkInt(0) >>> 16 != creator + 1 || owner < 0 || owner >= width) return false;

        return OnlineGame.DEADLOCKED.isMap(message.getShort(Rac4Constants.SETTINGS_MAP_OFFSET))
                && OnlineGame.DEADLOCKED.isMode(message.getByte(Rac4Constants.SETTINGS_MODE_OFFSET))
                && message.getByte(Rac4Constants.SETTINGS_PLAYERS_OFFSET) <= width
                && message.isFinite(Rac4Constants.SETTINGS_RANKS_OFFSET, 2 * Rac4Constants.OWN_SLOTS)
                && SeatRow.areValid(message, false, width);
    }

    /**
     * Checks the half with the slots past ten.
     * @param message The message.
     * @param width The number of client slots in the party.
     * @return Whether it has every row, each in range.
     */

    public static boolean isWideValid(GameMessage message, int width) {
        return message.getSize() == Rac4Constants.WIDE_SETTINGS_BYTES && message.getNetworkInt(0) > 0
                && message.isFinite(Rac4Constants.WIDE_RANKS_OFFSET, 2 * Rac4Constants.WIDE_ROWS) && SeatRow.areValid(message, true, width);
    }
}
