package com.openrac.api.model.request.web;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.WebDirectoryConstants;
import com.openrac.common.database.web.WebPrivacyRow;
import com.openrac.common.model.web.Visibility;

/**
 * Changes some website settings and keeps the rest.
 * @param profile Who sees the profile, or null to keep it.
 * @param lastSeen Who sees the last visit, or null to keep it.
 * @param matches Who sees the match history, or null to keep it.
 * @param leaderboards Whether the player appears on the boards, or null to keep it.
 * @param bio The player's own text, or null to keep it.
 */

public record WebPrivacyRequest(Visibility profile, Visibility lastSeen, Visibility matches, Boolean leaderboards, String bio) {

    /**
     * @param body The decoded body.
     * @return The request, or the caller's error.
     */

    public static WebPrivacyRequest parse(RequestBody body) {
        body.requireOnly("profile", "lastSeen", "matches", "leaderboards", "bio");

        // A change without a field changes nothing.
        if (body.isEmpty()) throw ApiException.invalid();

        // An absent flag keeps its setting.
        Boolean leaderboards = body.has("leaderboards") ? body.getFlag("leaderboards", true) : null;
        return new WebPrivacyRequest(parseVisibility(body, "profile"), parseVisibility(body, "lastSeen"), parseVisibility(body, "matches"),
                leaderboards, body.getText("bio", null, WebDirectoryConstants.MAX_BIO_LENGTH));
    }

    /**
     * @param body The decoded body.
     * @param name One of the visibility fields.
     * @return Its value, or null when absent.
     */

    private static Visibility parseVisibility(RequestBody body, String name) {
        // An absent field keeps its setting.
        if (!body.has(name)) return null;

        Visibility visibility = Visibility.find(body.getText(name, "", WebDirectoryConstants.MAX_VISIBILITY_LENGTH));

        // Only the three published words exist.
        if (visibility == null) throw ApiException.invalid();

        return visibility;
    }

    /**
     * @param current The settings in force.
     * @return The same settings with the sent fields replaced.
     */

    public WebPrivacyRow applyTo(WebPrivacyRow current) {
        return new WebPrivacyRow(choose(profile, current.profile()), choose(lastSeen, current.lastSeen()), choose(matches, current.matches()),
                choose(leaderboards, current.leaderboards()), choose(bio, current.bio()));
    }

    /**
     * @param sent The value sent, or null.
     * @param current The value in force.
     * @param <T> The setting's type.
     * @return The value to store.
     */

    private static <T> T choose(T sent, T current) {
        // An absent field keeps its setting.
        return sent == null ? current : sent;
    }
}
