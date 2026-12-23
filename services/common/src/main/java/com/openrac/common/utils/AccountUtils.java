package com.openrac.common.utils;

import com.openrac.common.system.constants.AccountConstants;

/**
 * Rules every service applies to account names.
 */

public final class AccountUtils {
    private AccountUtils() {}

    /**
     * @param name An account name as typed.
     * @return Whether it is short printable ASCII with no edge spaces.
     */

    public static boolean isValidName(String name) {
        return !name.isBlank() && name.length() <= AccountConstants.MAX_ACCOUNT_NAME_LENGTH && name.equals(name.strip())
                && name.chars().allMatch(character -> character >= AccountConstants.FIRST_PRINTABLE && character <= AccountConstants.LAST_PRINTABLE);
    }
}
