package com.openrac.common.database.web;

import com.openrac.common.model.web.Visibility;

/**
 * What a player shows on the website.
 * @param profile Who sees the profile.
 * @param lastSeen Who sees the last visit.
 * @param matches Who sees the match history.
 * @param leaderboards Whether the player appears on the boards.
 * @param bio The player's own text.
 */

public record WebPrivacyRow(Visibility profile, Visibility lastSeen, Visibility matches, boolean leaderboards, String bio) {

    /**
     * @return The published settings of a player who never changed them.
     */

    public static WebPrivacyRow initial() {
        return new WebPrivacyRow(Visibility.PUBLIC, Visibility.PUBLIC, Visibility.PRIVATE, true, "");
    }
}
