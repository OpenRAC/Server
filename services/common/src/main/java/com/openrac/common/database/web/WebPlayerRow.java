package com.openrac.common.database.web;

import com.openrac.common.system.constants.AccountConstants;

import java.time.Instant;
import java.util.Locale;

/**
 * An account as the website reads it, without any credential.
 * @param accountId The account.
 * @param name Its current name.
 * @param playerKey Its launcher key, empty before one is bound.
 * @param hasPassword Whether it set a website password.
 * @param role Its lowercase staff role, or "player".
 * @param lastLogin Its last sign-in, or null.
 * @param privacy What it shows to others.
 */

public record WebPlayerRow(long accountId, String name, String playerKey, boolean hasPassword, String role, Instant lastLogin, WebPrivacyRow privacy) {
    public static final String PLAYER_ROLE = "player";

    /**
     * @return Whether a launcher key owns the account.
     */

    public boolean isBound() {
        return !playerKey.isEmpty();
    }

    /**
     * @return Whether the account holds a staff role.
     */

    public boolean isStaff() {
        return !role.equals(PLAYER_ROLE);
    }

    /**
     * @return The start of the launcher key, which tells similar names apart.
     */

    public String getTag() {
        // Only a bound key gives an account a tag.
        return isBound() ? playerKey.substring(0, AccountConstants.TAG_LENGTH).toUpperCase(Locale.ROOT) : "";
    }
}
