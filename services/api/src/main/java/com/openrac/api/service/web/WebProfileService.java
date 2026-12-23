package com.openrac.api.service.web;

import com.openrac.api.model.message.web.WebMatchResponse;
import com.openrac.api.model.message.web.WebProfileResponse;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.system.constants.WebDirectoryConstants;
import com.openrac.common.database.web.WebPlayerRow;

import java.util.List;

/**
 * Reads a player's profile. The last visit and the recent games have their own privacy settings.
 */

public final class WebProfileService {
    private final WebLeaderboardService leaderboards;
    private final WebMatchService matches;
    private final WebClanService clans;

    /**
     * @param leaderboards Adds up the totals.
     * @param matches Reads the recent games.
     * @param clans Reads the clan.
     */

    public WebProfileService(WebLeaderboardService leaderboards, WebMatchService matches, WebClanService clans) {
        this.leaderboards = leaderboards;
        this.matches = matches;
        this.clans = clans;
    }

    /**
     * @param viewer Who reads it.
     * @param name The player's current name, in any case.
     * @return The profile, which looks unknown when hidden.
     */

    public WebProfileResponse getProfile(WebViewer viewer, String name) {
        WebPlayerRow player = viewer.requirePlayer(name);

        // A hidden profile must not confirm that the player exists.
        if (!viewer.canSeeProfile(player)) throw ApiException.missing();

        long accountId = player.accountId();
        return new WebProfileResponse(accountId, player.name(), player.getTag(), player.role(), player.privacy().bio(),
                leaderboards.getTotals(viewer, accountId), getLastSeen(viewer, player), getMatches(viewer, player), clans.getClanOf(viewer, accountId));
    }

    /**
     * @param viewer Who reads it.
     * @param player A player whose profile the reader may see.
     * @return Its last visit, or null when hidden or unknown.
     */

    private String getLastSeen(WebViewer viewer, WebPlayerRow player) {
        boolean shown = player.lastLogin() != null && viewer.canSeeLastSeen(player);

        // The field stays out rather than hint at a hidden visit.
        return shown ? player.lastLogin().toString() : null;
    }

    /**
     * @param viewer Who reads it.
     * @param player A player whose profile the reader may see.
     * @return Its recent games, or null when hidden.
     */

    private List<WebMatchResponse> getMatches(WebViewer viewer, WebPlayerRow player) {
        // The field stays out rather than show an empty history.
        return viewer.canSeeMatches(player) ? matches.getMatches(viewer, player.accountId(), WebDirectoryConstants.PROFILE_MATCHES, 0) : null;
    }
}
