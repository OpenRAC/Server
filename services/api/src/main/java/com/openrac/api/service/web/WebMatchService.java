package com.openrac.api.service.web;

import com.openrac.api.model.message.web.WebMatchPlayerResponse;
import com.openrac.api.model.message.web.WebMatchResponse;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.utils.GameNames;
import com.openrac.api.utils.TimeUtils;
import com.openrac.common.database.web.WebGamePlayerRow;
import com.openrac.common.database.web.WebGameRow;
import com.openrac.common.database.web.WebPlayerRow;
import com.openrac.common.model.results.SignedResult;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads finished games, leaving out every player who hides them.
 */

public final class WebMatchService {

    /**
     * @param viewer Who reads it.
     * @param id The game's id.
     * @return The game, which looks unknown when all its players are hidden.
     */

    public WebMatchResponse getMatch(WebViewer viewer, String id) {
        WebGameRow game = viewer.getGames().findById(id);

        // Ids come from the address bar.
        if (game == null) throw ApiException.missing();

        WebMatchResponse match = describe(viewer, game);

        // Nobody may infer that a hidden scoreboard exists.
        if (match.players().isEmpty()) throw ApiException.missing();

        return match;
    }

    /**
     * @param viewer Who reads them.
     * @param accountId A player whose history the reader may see.
     * @param limit The most games returned.
     * @param offset How many of the newest games to skip.
     * @return Its games, newest first.
     */

    public List<WebMatchResponse> getMatches(WebViewer viewer, long accountId, int limit, int offset) {
        return viewer.getGames().findByAccount(accountId, limit, offset).stream().map(game -> describe(viewer, game)).toList();
    }

    /**
     * @param viewer Who reads it.
     * @param game A finished game.
     * @return The game with the players the reader may see.
     */

    private WebMatchResponse describe(WebViewer viewer, WebGameRow game) {
        List<WebMatchPlayerResponse> players = new ArrayList<>();

        for (WebGamePlayerRow line : game.players()) {
            WebPlayerRow player = viewer.getPlayer(line.accountId());

            // Players must allow both their profile and their history.
            if (player != null && viewer.canSeeProfile(player) && viewer.canSeeMatches(player)) players.add(WebMatchPlayerResponse.of(player, line));
        }

        return new WebMatchResponse(game.id(), TimeUtils.toIso(game.ended()), game.map(), GameNames.getMapName(SignedResult.FAMILY, game.map()), game.mode(),
                GameNames.getModeName(SignedResult.FAMILY, game.map(), game.mode()), game.duration(), players);
    }
}
