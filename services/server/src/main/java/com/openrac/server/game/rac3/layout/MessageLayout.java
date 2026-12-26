package com.openrac.server.game.rac3.layout;

import com.openrac.common.net.packets.model.relay.RelayKind;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.server.game.room.GameMessage;
import com.openrac.server.system.constants.Rac3Constants;
import com.openrac.server.system.constants.MessageConstants;

/**
 * Checks a send's body against the layout of its kind. Only shapes a console can send pass; who may
 * send them is the relay's question.
 */

public final class MessageLayout {
    private MessageLayout() {}

    /**
     * Checks a body against the layout of its kind.
     * @param message The message.
     * @param width The number of client slots in the party.
     * @return Whether the body is a layout the console can send.
     */

    public static boolean isValid(GameMessage message, int width) {
        RelayKind kind = message.kind();
        int size = message.getSize();

        return switch (kind) {
            // Room packets start with the class byte of the game's channels.
            case ROOM_PACKET -> size >= 2 && message.getByte(0) == NetworkConstants.ROOM_CHANNEL_CLASS && RoomPacketLayout.isValid(message, width);
            // Objects are settings or player records.
            case OBJECT -> ObjectLayout.isValid(message, width);
            // A release names one positive object id.
            case OBJECT_RELEASE -> size == Integer.BYTES && message.getNetworkInt(0) > 0;
            // The settings' second half, with or without a revision.
            case OBJECT_WIDE -> (size == getWideSettingsBytes(width) || size == getWideSettingsBytes(width) + Integer.BYTES)
                    && message.getNetworkInt(0) > 0;
            case MATCH_END_WIDE -> isWideScores(message);
            case ROOM_STATE -> RosterLayout.isValid(message, width);
            case ROOM_REQUEST -> isStagingRequest(message);
            // An empty send has no payload.
            case REPLAY -> size == 0;
            // This send is empty or one flag byte of value one.
            case KINDS -> size == 0 || size == 1 && message.getByte(0) == 1;
            // A request has a number, a part its answer's header too.
            case WORLD_REQUEST -> size == Integer.BYTES;
            case WORLD -> size > Rac3Constants.WORLD_HEADER_BYTES && size <= Rac3Constants.WORLD_PART_BYTES;
            case null, default -> false;
        };
    }

    /**
     * @param width The number of client slots in the party.
     * @return The bytes of the settings' second half, without its revision.
     */

    public static int getWideSettingsBytes(int width) {
        // The first half's talking bits end at sixteen players.
        return Rac3Constants.WIDE_SETTINGS_BYTES + (width > MessageConstants.SHORT_PLAYERS ? Rac3Constants.TALKING_BYTES : 0);
    }

    /**
     * Checks the final scores of the players past the eighth.
     * @param message The message.
     * @return Whether its size matches the party it names.
     */

    private static boolean isWideScores(GameMessage message) {
        // The first byte is the party's width.
        if (message.getSize() < 1) return false;

        int players = message.getByte(0);

        return players > Rac3Constants.RETAIL_CLIENTS && players <= MessageConstants.MAX_CLIENTS
                && message.getSize() == 1 + Rac3Constants.WIDE_SCORE_BYTES * (players - Rac3Constants.RETAIL_CLIENTS);
    }

    /**
     * Checks a member's request for a staging change.
     * @param message The message.
     * @return Whether its player, team, skin and names are in range.
     */

    private static boolean isStagingRequest(GameMessage message) {
        int size = message.getSize();

        // A staging request has two sizes, the longer one carries names.
        if (size != 8 && size != 37) return false;
        // The version byte, then the console's first or second player.
        if (message.getByte(0) != 1 || message.getByte(1) >= 2) return false;
        // Then the team, the skin and an action of zero or six.
        if (message.getShort(2) >= MessageConstants.MAX_CLIENTS || message.getShort(4) >= MessageConstants.SKINS
                || message.getShort(6) != 0 && message.getShort(6) != 6) return false;
        // The short request ends here.
        if (size == 8) return true;

        return message.getByte(8) > 0 && message.getByte(8) <= 15 && message.getInt(9) != 0
                && message.isTerminated(13, MessageConstants.NAME_BYTES) && message.isTerminated(29, Rac3Constants.CLAN_TAG_BYTES);
    }
}
