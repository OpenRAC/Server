package com.openrac.api.model.message.web;

import com.openrac.common.database.web.WebPrivacyRow;

/**
 * The website settings only their owner reads.
 * @param profile Who sees the profile.
 * @param lastSeen Who sees the last visit.
 * @param matches Who sees the match history.
 * @param leaderboards Whether the player appears on the boards.
 * @param bio The player's own text.
 */

public record WebPrivacyResponse(String profile, String lastSeen, String matches, boolean leaderboards, String bio) {

    /**
     * @param privacy The stored settings.
     * @return The same settings as the website reads them.
     */

    public static WebPrivacyResponse of(WebPrivacyRow privacy) {
        return new WebPrivacyResponse(privacy.profile().getLabel(), privacy.lastSeen().getLabel(), privacy.matches().getLabel(),
                privacy.leaderboards(), privacy.bio());
    }
}
