package com.openrac.server.game.rac4.layout;

import com.openrac.common.net.packets.model.rac4.RoomChannel;
import com.openrac.server.game.room.GameMessage;
import com.openrac.server.game.room.PadStream;
import com.openrac.server.game.room.PlayerNumber;
import com.openrac.server.system.constants.MessageConstants;
import com.openrac.server.system.constants.Rac4Constants;

/**
 * Checks a room packet, told apart by its channel byte. Sizes count the bytes after the class and
 * channel bytes; offsets count from the class byte.
 */

public final class ChannelLayout {
    private ChannelLayout() {}

    /**
     * Checks a room packet against its channel's layout.
     * @param message The message.
     * @param width The number of client slots in the party.
     * @return Whether the packet fits.
     */

    public static boolean isValid(GameMessage message, int width) {
        int size = message.getSize() - 2;

        return switch (RoomChannel.get(message.getByte(1))) {
            // Both name their player in byte 2.
            case PLAYER_STATE_CHANGE -> size == 28 && message.getByte(2) < width;
            case PLAYER_SPAWN -> size == 32 && message.getByte(2) < width;
            case DAMAGE_EVENT -> size == 28 && isDamage(message, width);
            case PROXIMITY_TRIGGER -> size == 3;
            case VEHICLE_UPDATE -> isVehicle(message, size, width);
            case PLAYER_KILLED -> size == 24 && isKill(message, width);
            case MATCH_STATE -> size == Rac4Constants.MATCH_STATE_BYTES;
            case PLAYER_STATE_STREAM -> PadStream.isValid(message, size);
            case OBJECT_LINK -> size == 8;
            // Bits 4 to 9 of the first word count its arguments.
            case GUBER_EVENT -> size >= Rac4Constants.EVENT_HEADER_BYTES && size == Rac4Constants.EVENT_HEADER_BYTES + (message.getInt(2) >> 4 & 63)
                    && PlayerNumber.isKnown(message.getInt(10), width);
            case HIT_CLAIM -> isHitClaim(message, size, width);
            case WEAPON_FIRE -> size == 40 && PlayerNumber.getShooter(message, width) < width && PlayerNumber.isKnown(message.getInt(10), width);
            // The push and the player it moves.
            case KNOCKBACK -> size == 16 && PlayerNumber.isPushed(message, width) && message.isFinite(2, 3);
            case JUGGERNAUT, PLAY_ON_ALONE -> size == 1 && isPlayerOrNobody(message.getByte(2), width);
            case ROOM_JOIN_REQUEST -> size == 88 && isJoin(message, width);
            case SLOT_UPDATE -> size == 32 && isSlotState(message, width);
            case ROOM_JOIN_ANSWER -> size == 248 && isJoinAnswer(message, width);
            // A zero or one flag.
            case TALKING_FLAG -> size == 4 && (message.getInt(2) == 0 || message.getInt(2) == 1);
            case MATCH_RULES -> size == Rac4Constants.RULES_BYTES;
            // Nobody has seen the game use the rest.
            case null, default -> false;
        };
    }

    /**
     * Checks the ids of a damage event. A mine's has its flags where a shot has its shooter.
     * @param message The message.
     * @param width The number of client slots in the party.
     * @return Whether every player it names can be in the room.
     */

    private static boolean isDamage(GameMessage message, int width) {
        // A mine names its owner in the high half of its number.
        if (message.getByte(Rac4Constants.DAMAGE_KIND_OFFSET) == Rac4Constants.MINE_KIND)
            return PlayerNumber.isKnown(message.getInt(18), width) && message.getInt(22) >>> 16 < width;

        return PlayerNumber.isKnown(message.getInt(14), width) && PlayerNumber.isKnown(message.getInt(18), width)
                && PlayerNumber.isKnown(message.getInt(22), width);
    }

    /**
     * @param message The message.
     * @param size Its size after the channel byte.
     * @param width The number of client slots in the party.
     * @return Whether it is a vehicle's state in one of its two sizes.
     */

    private static boolean isVehicle(GameMessage message, int size, int width) {
        // The first byte says which size it is.
        if (size < 1 || size != ((message.getByte(2) & 4) != 0 ? Rac4Constants.SHORT_VEHICLE_BYTES : Rac4Constants.VEHICLE_BYTES)) return false;

        return (message.getByte(9) & 15) == Rac4Constants.VEHICLE_CATEGORY && PlayerNumber.isKnown(message.getInt(6), width);
    }

    /**
     * Checks a kill, whose weapon, text and spoken line index the game's tables.
     * @param message The message.
     * @param width The number of client slots in the party.
     * @return Whether everything it names exists.
     */

    private static boolean isKill(GameMessage message, int width) {
        int text = (short) message.getShort(18);
        int line = (short) message.getShort(20);

        return (message.getByte(2) < width || message.getByte(2) == MessageConstants.UNSET_BYTE) && message.getByte(4) < width
                && message.getByte(6) < Rac4Constants.KILL_WEAPONS && PlayerNumber.isKnown(message.getInt(10), width)
                && (text == -1 || text >= Rac4Constants.FIRST_KILL_TEXT && text <= Rac4Constants.LAST_KILL_TEXT)
                && (line == -1 || line >= Rac4Constants.FIRST_KILL_LINE && line <= Rac4Constants.LAST_KILL_LINE);
    }

    /**
     * @param message The message.
     * @param size Its size after the channel byte.
     * @param width The number of client slots in the party.
     * @return Whether both players are seats of the room and its floats are real.
     */

    private static boolean isHitClaim(GameMessage message, int size, int width) {
        return size == MessageConstants.HIT_CLAIM_BYTES && message.getByte(MessageConstants.HIT_CLAIM_TARGET_OFFSET) < width
                && message.getByte(MessageConstants.HIT_CLAIM_SHOOTER_OFFSET) < width
                && message.isFinite(MessageConstants.HIT_CLAIM_FLOATS_OFFSET, MessageConstants.HIT_CLAIM_FLOATS);
    }

    /**
     * @param player A byte with a player.
     * @param width The number of client slots in the party.
     * @return Whether it is a seat of the room, or 255 for nobody.
     */

    private static boolean isPlayerOrNobody(int player, int width) {
        return player == MessageConstants.UNSET_BYTE || PlayerNumber.getSlot(player, width) < width;
    }

    /**
     * Checks a request to join. The host adds its two counts up and writes a kept place for each of
     * the second.
     * @param message The message.
     * @param width The number of client slots in the party.
     * @return Whether both counts fit the room and its names end.
     */

    private static boolean isJoin(GameMessage message, int width) {
        int players = message.getInt(2);
        int kept = message.getInt(14);

        return players >= 1 && players <= Rac4Constants.LOCAL_PLAYERS && kept >= 0 && kept <= width - players
                && message.isTerminated(50, MessageConstants.NAME_BYTES) && message.isTerminated(66, MessageConstants.NAME_BYTES)
                && message.isTerminated(82, Rac4Constants.CLAN_TAG_BYTES);
    }

    /**
     * @param message The message.
     * @param width The number of client slots in the party.
     * @return Whether its slot, state and names are in range.
     */

    private static boolean isSlotState(GameMessage message, int width) {
        int slot = message.getInt(2);

        return slot >= 0 && slot < width && message.getByte(8) <= Rac4Constants.MAX_SEAT_STATE
                && message.isTerminated(9, MessageConstants.NAME_BYTES) && message.isTerminated(25, Rac4Constants.CLAN_TAG_BYTES);
    }

    /**
     * @param message The message.
     * @param width The number of client slots in the party.
     * @return Whether the answer, its slot and every name it brings are in range.
     */

    private static boolean isJoinAnswer(GameMessage message, int width) {
        int answer = message.getInt(2);

        // The answers start at one.
        if (answer < 1 || answer > Rac4Constants.MAX_JOIN_ANSWER || message.getByte(6) >= width) return false;

        for (int i = 0; i < Rac4Constants.OWN_SLOTS; i++)
            // Names are copied up to their zero byte.
            if (!message.isTerminated(7 + MessageConstants.NAME_BYTES * i, MessageConstants.NAME_BYTES)
                    || !message.isTerminated(167 + Rac4Constants.CLAN_FIELD_BYTES * i, Rac4Constants.CLAN_FIELD_BYTES)) return false;

        return true;
    }
}
