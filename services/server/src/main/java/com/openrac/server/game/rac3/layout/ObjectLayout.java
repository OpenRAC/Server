package com.openrac.server.game.rac3.layout;

import com.openrac.common.net.packets.model.rac3.GameMode;
import com.openrac.server.game.room.GameMessage;
import com.openrac.server.system.constants.Rac3Constants;
import com.openrac.server.system.constants.MessageConstants;

/**
 * Checks a net object's creation: a player, or the settings the whole party shares.
 */

final class ObjectLayout {
    private ObjectLayout() {}

    /**
     * Checks a settings or player object, told apart by its size.
     * @param message The message.
     * @param width The number of client slots in the party.
     * @return Whether the object fits one of the two layouts.
     */

    static boolean isValid(GameMessage message, int width) {
        return switch (message.getSize()) {
            case Rac3Constants.PLAYER_OBJECT_BYTES -> hasClientCreator(message, width) && isPlayer(message, width);
            // Newer hosts append a revision and a reserved word.
            case Rac3Constants.SHORT_SETTINGS_BYTES, Rac3Constants.REVISION_SETTINGS_BYTES, Rac3Constants.FULL_SETTINGS_BYTES ->
                    hasClientCreator(message, width) && isSettings(message, width);
            default -> false;
        };
    }

    /**
     * @param message The object.
     * @param width The number of client slots in the party.
     * @return Whether its id is positive and a client of the party created it.
     */

    private static boolean hasClientCreator(GameMessage message, int width) {
        int creator = message.getNetworkInt(MessageConstants.OBJECT_CREATOR_OFFSET);

        return message.getNetworkInt(0) > 0 && creator >= 0 && creator < width;
    }

    /**
     * @param message The object.
     * @param width The number of client slots in the party.
     * @return Whether it is a player that belongs to its creator and a party slot.
     */

    private static boolean isPlayer(GameMessage message, int width) {
        int slot = message.getInt(Rac3Constants.PLAYER_SLOT_OFFSET);

        return message.getNetworkInt(MessageConstants.OBJECT_CLASS_OFFSET) == 0
                && message.getNetworkInt(MessageConstants.OBJECT_OWNER_OFFSET) == message.getNetworkInt(MessageConstants.OBJECT_CREATOR_OFFSET)
                && slot >= 0 && slot < width && message.isFinite(16, 3) && message.isFinite(32, 3);
    }

    /**
     * @param message The object.
     * @param width The number of client slots in the party.
     * @return Whether it is a settings object with a map, mode and player count in range.
     */

    private static boolean isSettings(GameMessage message, int width) {
        int owner = message.getNetworkInt(MessageConstants.OBJECT_OWNER_OFFSET);
        int map = message.getShort(Rac3Constants.SETTINGS_MAP_OFFSET);
        int players = message.getInt(Rac3Constants.SETTINGS_PLAYERS_OFFSET);

        // Settings are shared, so the owner is the creator or nobody.
        if (message.getNetworkInt(MessageConstants.OBJECT_CLASS_OFFSET) != 1
                || owner != message.getNetworkInt(MessageConstants.OBJECT_CREATOR_OFFSET) && owner != -1) return false;

        return map >= Rac3Constants.FIRST_MAP && map <= Rac3Constants.LAST_MAP
                && GameMode.get(message.getInt(Rac3Constants.SETTINGS_MODE_OFFSET)) != null && players >= 0 && players <= width;
    }
}
