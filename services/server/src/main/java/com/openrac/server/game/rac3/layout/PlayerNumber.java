package com.openrac.server.game.rac3.layout;

import com.openrac.server.game.rac3.Rac3Message;
import com.openrac.server.system.constants.Rac3Constants;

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
        return width > Rac3Constants.SHORT_PLAYERS;
    }

    /**
     * @param uid The id of a player, unit or shot.
     * @param width The number of client slots in the party.
     * @return The client that made it.
     */

    public static int getCreator(int uid, int width) {
        int creator = uid >>> 28;

        // Smaller rooms never set the bit, so there it proves nothing.
        return isLarge(width) && (uid & Rac3Constants.UID_FIFTH_BIT) != 0 ? creator + Rac3Constants.SHORT_PLAYERS : creator;
    }

    /**
     * @param message A WEAPON_FIRE packet.
     * @param width The number of client slots in the party.
     * @return The slot of the player who shoots.
     */

    public static int getShooter(Rac3Message message, int width) {
        // Only large rooms put a player's fifth bit here.
        return message.getByte(Rac3Constants.SHOT_PLAYER_OFFSET) & (isLarge(width) ? Rac3Constants.LARGE_PLAYER_MASK : Rac3Constants.SHORT_PLAYER_MASK);
    }

    /**
     * Checks a shot's player byte, whose two high bits are the game's flags.
     * @param message A WEAPON_FIRE packet.
     * @param width The number of client slots in the party.
     * @return Whether it names a slot of the party and nothing else.
     */

    static boolean isShooter(Rac3Message message, int width) {
        // A large room uses one of the bits the game leaves clear.
        int unused = isLarge(width) ? Rac3Constants.SHOT_UNUSED_BITS & ~Rac3Constants.LARGE_PLAYER_MASK : Rac3Constants.SHOT_UNUSED_BITS;

        return getShooter(message, width) < width && (message.getByte(Rac3Constants.SHOT_PLAYER_OFFSET) & unused) == 0;
    }

    /**
     * Checks the player of a push. The game shares its byte with a rocket's number, so a large room
     * has the whole slot in the last byte too, and both must agree.
     * @param message A KNOCKBACK packet.
     * @param width The number of client slots in the party.
     * @return Whether it names a slot of the party.
     */

    static boolean isPushed(Rac3Message message, int width) {
        int low = message.getByte(Rac3Constants.PUSH_PLAYER_OFFSET) & Rac3Constants.SHORT_PLAYER_MASK;
        // Older clients leave the last byte unset.
        int slot = isLarge(width) ? message.getByte(Rac3Constants.PUSH_SLOT_OFFSET) : low;

        return slot < width && (slot & Rac3Constants.SHORT_PLAYER_MASK) == low;
    }
}
