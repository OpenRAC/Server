package com.openrac.server.game.rac4;

import com.openrac.common.net.packets.model.relay.RelayKind;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.server.game.rac4.layout.ChannelLayout;
import com.openrac.server.game.rac4.layout.SettingsLayout;
import com.openrac.server.game.room.GameMessage;
import com.openrac.server.system.constants.MessageConstants;
import com.openrac.server.system.constants.Rac4Constants;

/**
 * Reads the sends of Deadlocked. Only shapes a console can send pass. Who may send them is the
 * relay's question.
 */

public final class Rac4Message {
    private Rac4Message() {}

    /**
     * Parses a send and checks it against the console's fixed layouts.
     * @param data The raw send, kind byte first.
     * @param width The number of client slots in the party.
     * @return The message, or null when it is malformed.
     */

    public static GameMessage decode(byte[] data, int width) {
        GameMessage message = GameMessage.open(data, width);

        return message != null && isValid(message, width) ? message : null;
    }

    /**
     * Checks a body against the layout of its kind.
     * @param message The message.
     * @param width The number of client slots in the party.
     * @return Whether the body is a layout the console can send.
     */

    private static boolean isValid(GameMessage message, int width) {
        RelayKind kind = message.kind();
        int size = message.getSize();

        return switch (kind) {
            // Room packets start with the class byte of the game's channels.
            case ROOM_PACKET -> size >= 2 && message.getByte(0) == NetworkConstants.ROOM_CHANNEL_CLASS && ChannelLayout.isValid(message, width);
            // The size tells the two objects apart.
            case OBJECT -> size == Rac4Constants.PLAYER_OBJECT_BYTES ? isPlayer(message, width) : SettingsLayout.isValid(message, width);
            // A release names one positive object id.
            case OBJECT_RELEASE -> size == Integer.BYTES && message.getNetworkInt(0) > 0;
            // Narrow rooms have no slots past the game's own.
            case OBJECT_WIDE -> width > Rac4Constants.OWN_SLOTS && SettingsLayout.isWideValid(message, width);
            case MATCH_END_WIDE -> isWideScores(message, width);
            // An empty send has no payload.
            case REPLAY, KINDS -> size == 0;
            // The port has no staging of its own here.
            case null, default -> false;
        };
    }

    /**
     * @param message The object.
     * @param width The number of client slots in the party.
     * @return Whether it is a player that belongs to its creator and a party slot.
     */

    private static boolean isPlayer(GameMessage message, int width) {
        int creator = message.getNetworkInt(MessageConstants.OBJECT_CREATOR_OFFSET);
        int slot = message.getInt(Rac4Constants.PLAYER_SLOT_OFFSET);

        return creator >= 0 && creator < width && message.getNetworkInt(0) >>> 16 == creator + 1
                && message.getNetworkInt(MessageConstants.OBJECT_CLASS_OFFSET) == 0
                && message.getNetworkInt(MessageConstants.OBJECT_OWNER_OFFSET) == creator && slot >= 0 && slot < width;
    }

    /**
     * Checks the scores of the players past the tenth.
     * @param message The message.
     * @param width The number of client slots in the party.
     * @return Whether its size matches the party, which it names first.
     */

    private static boolean isWideScores(GameMessage message, int width) {
        return width > Rac4Constants.OWN_SLOTS && message.getSize() == 1 + Rac4Constants.SCORE_BYTES * (width - Rac4Constants.OWN_SLOTS)
                && message.getByte(0) == width;
    }
}
