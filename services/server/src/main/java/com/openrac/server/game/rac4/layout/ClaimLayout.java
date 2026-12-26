package com.openrac.server.game.rac4.layout;

import com.openrac.server.game.room.GameMessage;
import com.openrac.server.system.constants.MessageConstants;
import com.openrac.server.system.constants.Rac4Constants;

/**
 * Checks a hit claim as the game that gets it does, so that none is dropped there. Whether the
 * shooter could hit is for the target to decide, who knows where everybody is.
 */

final class ClaimLayout {
    private ClaimLayout() {}

    /**
     * @param message The claim, of the right size.
     * @param width The number of client slots in the party.
     * @return Whether it names two players, a weapon that claims hits and a possible hit.
     */

    static boolean isValid(GameMessage message, int width) {
        int target = message.getByte(MessageConstants.HIT_CLAIM_TARGET_OFFSET);
        int shooter = message.getByte(MessageConstants.HIT_CLAIM_SHOOTER_OFFSET);
        int weapon = message.getByte(Rac4Constants.CLAIM_WEAPON_OFFSET);
        float damage = message.getFloat(Rac4Constants.CLAIM_DAMAGE_OFFSET);

        return target < width && shooter < width && target != shooter && weapon >= 1 && weapon <= Rac4Constants.LAST_CLAIM_WEAPON
                && (message.getByte(Rac4Constants.CLAIM_BITS_OFFSET) & ~Rac4Constants.CLAIM_BITS) == 0
                && (message.getInt(Rac4Constants.CLAIM_FLAGS_OFFSET) & ~Rac4Constants.CLAIM_FLAGS) == 0
                && message.isFinite(MessageConstants.HIT_CLAIM_FLOATS_OFFSET, MessageConstants.HIT_CLAIM_FLOATS)
                && damage > 0 && damage < Rac4Constants.CLAIM_LIMIT && isPossible(message);
    }

    /**
     * @param message The claim.
     * @return Whether its push has a real force and the target was seen inside the map.
     */

    private static boolean isPossible(GameMessage message) {
        for (int i = 0; i < Rac4Constants.CLAIM_PUSH_FLOATS; i++)
            // It throws the target, so it stays small.
            if (Math.abs(message.getFloat(Rac4Constants.CLAIM_PUSH_OFFSET + Float.BYTES * i)) >= Rac4Constants.CLAIM_LIMIT) return false;

        for (int i = 0; i < Rac4Constants.CLAIM_PLACE_FLOATS; i++) {
            float place = message.getFloat(Rac4Constants.CLAIM_PLACE_OFFSET + Float.BYTES * i);

            // Maps start at zero.
            if (place < 0 || place > Rac4Constants.MAP_LENGTH) return false;
        }

        return true;
    }
}
