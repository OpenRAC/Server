package com.openrac.common.net.packets.model.party;

import com.openrac.common.system.constants.RoomConstants;

/**
 * Room addresses shared by the signed social inbox and JOIN2.
 */

public final class Invitation {

    private Invitation() {}

    /**
     * @param code Room part of an invitation, without the endpoint.
     * @return Whether a region could have generated this code.
     */

    public static boolean isValid(String code) {
        return code.length() == RoomConstants.CODE_LENGTH && code.chars().allMatch(character -> character < 128
                && RoomConstants.CODE_ALPHABET.indexOf(Character.toUpperCase(character)) >= 0);
    }
}
