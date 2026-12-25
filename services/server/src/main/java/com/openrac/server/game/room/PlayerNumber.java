package com.openrac.server.game.room;

import com.openrac.server.system.constants.MessageConstants;

/**
 * Reads the players a message names. The game has four bits for one. In rooms of more than sixteen
 * the fifth is where the game leaves room: bit 23 of an id, the shot's own byte, and the last byte
 * of a push.
 */

public final class PlayerNumber {
    private PlayerNumber() {}

    /**
     * @param width The number of client slots in the party.
     * @return Whether its players need the fifth bit.
     */

    private static boolean isLarge(int width) {
        return width > MessageConstants.SHORT_PLAYERS;
    }

    /**
     * @param uid The id of a player, unit or shot.
     * @param width The number of client slots in the party.
     * @return The client that made it.
     */

    public static int getCreator(int uid, int width) {
        int creator = uid >>> 28;

        // Smaller rooms never set the bit, so there it proves nothing.
        return isLarge(width) && (uid & MessageConstants.UID_FIFTH_BIT) != 0 ? creator + MessageConstants.SHORT_PLAYERS : creator;
    }

    /**
     * @param uid The id of a player, a shot or one of the map's own objects.
     * @param width The number of client slots in the party.
     * @return Whether a client of the party made it, or nobody did.
     */

    public static boolean isKnown(int uid, int width) {
        int creator = getCreator(uid, width);
        // The map's own objects have the highest number.
        int nobody = isLarge(width) ? MessageConstants.LARGE_PLAYER_MASK : MessageConstants.SHORT_PLAYER_MASK;

        return uid == -1 || creator < width || creator == nobody;
    }

    /**
     * @param message A WEAPON_FIRE packet.
     * @param width The number of client slots in the party.
     * @return The slot of the player who shoots.
     */

    public static int getShooter(GameMessage message, int width) {
        return getSlot(message.getByte(MessageConstants.SHOT_PLAYER_OFFSET), width);
    }

    /**
     * @param value A byte with a player and bits of the game's own.
     * @param width The number of client slots in the party.
     * @return The player's slot.
     */

    public static int getSlot(int value, int width) {
        // Only large rooms put a player's fifth bit here.
        return value & (isLarge(width) ? MessageConstants.LARGE_PLAYER_MASK : MessageConstants.SHORT_PLAYER_MASK);
    }

    /**
     * Checks a shot's player byte, whose two high bits are the game's flags.
     * @param message A WEAPON_FIRE packet.
     * @param width The number of client slots in the party.
     * @return Whether it names a slot of the party and nothing else.
     */

    public static boolean isShooter(GameMessage message, int width) {
        // A large room uses one of the bits the game leaves clear.
        int unused = isLarge(width) ? MessageConstants.SHOT_UNUSED_BITS & ~MessageConstants.LARGE_PLAYER_MASK : MessageConstants.SHOT_UNUSED_BITS;

        return getShooter(message, width) < width && (message.getByte(MessageConstants.SHOT_PLAYER_OFFSET) & unused) == 0;
    }

    /**
     * Checks the player of a push. The game shares its byte with a rocket's number, so a large room
     * has the whole slot in the last byte too, and both must agree.
     * @param message A KNOCKBACK packet.
     * @param width The number of client slots in the party.
     * @return Whether it names a slot of the party.
     */

    public static boolean isPushed(GameMessage message, int width) {
        int low = message.getByte(MessageConstants.PUSH_PLAYER_OFFSET) & MessageConstants.SHORT_PLAYER_MASK;
        // Older clients leave the last byte unset.
        int slot = isLarge(width) ? message.getByte(MessageConstants.PUSH_SLOT_OFFSET) : low;

        return slot < width && (slot & MessageConstants.SHORT_PLAYER_MASK) == low;
    }
}
