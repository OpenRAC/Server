package com.openrac.net.packets.model;

import com.openrac.net.NetworkConstants;

/** Room addresses shared by the signed social inbox and JOIN2. */

public final class Invitation {
    private Invitation() {}

    /**
     * @param code Room part of an invitation, without the endpoint.
     * @return Whether a region could have generated this code.
     */

    public static boolean valid(String code) {
        return code.length() == NetworkConstants.CODE_LENGTH && code.chars().allMatch(character -> character < 128
                && NetworkConstants.CODE_ALPHABET.indexOf(Character.toUpperCase(character)) >= 0);
    }
}
