package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.net.http.Access;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.PageRequest;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.web.Leaderboard;
import com.openrac.api.service.web.WebServiceRegistry;
import com.openrac.api.service.web.WebViewer;
import com.openrac.api.utils.FilterUtils;
import com.openrac.common.model.games.OnlineGame;

import java.util.Set;

/**
 * The website's public pages: servers, players, clans, games and leaderboards. A signed-in reader
 * also sees what friends share.
 */

public final class WebDirectoryController implements Controller {
    private static final Set<String> seasons = Set.of("all"); // The hub keeps no seasons yet.
    private final WebServiceRegistry services;

    /**
     * @param services The website's services.
     */

    public WebDirectoryController(WebServiceRegistry services) {
        this.services = services;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.of(HttpMethod.GET, "/v1/web/servers", Access.WEBSITE_VISITOR, "WEB_SERVERS").handle(this::handleServers));
        routes.add(Route.of(HttpMethod.GET, "/v1/web/players/{name:name}", Access.WEBSITE_VISITOR, "WEB_PROFILE").handle(this::handleProfile));
        routes.add(Route.of(HttpMethod.GET, "/v1/web/clans/{tag:name}", Access.WEBSITE_VISITOR, "WEB_CLAN").handle(this::handleClan));
        routes.add(Route.of(HttpMethod.GET, "/v1/web/matches/{match}", Access.WEBSITE_VISITOR, "WEB_MATCH").handle(this::handleMatch));
        routes.add(Route.of(HttpMethod.GET, "/v1/web/leaderboards/{board}", Access.WEBSITE_VISITOR, "WEB_LEADERBOARD").filters("season", "search", "game")
                .handle(this::handleLeaderboard));
        routes.add(Route.of(HttpMethod.GET, "/v1/web/me/stats", Access.WEBSITE_PLAYER, "WEB_STATS").handle(this::handleOwnStats));
        routes.add(Route.of(HttpMethod.GET, "/v1/web/me/matches", Access.WEBSITE_PLAYER, "WEB_MATCHES").handle(this::handleOwnMatches));
    }

    /**
     * @param context The request.
     * @return The game servers and their visible players.
     */

    private MessageResponse handleServers(ApiContext context) {
        PageRequest page = context.getPage();
        return page.toResponse(services.getServers().getServers(open(context), page.getProbe(), page.offset()));
    }

    /**
     * @param context The request.
     * @return A player's profile.
     */

    private MessageResponse handleProfile(ApiContext context) {
        return services.getProfiles().getProfile(open(context), context.getRequest().getParameter("name"));
    }

    /**
     * @param context The request.
     * @return A clan and its visible members.
     */

    private MessageResponse handleClan(ApiContext context) {
        return services.getClans().getClan(open(context), context.getRequest().getParameter("tag"));
    }

    /**
     * @param context The request.
     * @return A finished game.
     */

    private MessageResponse handleMatch(ApiContext context) {
        return services.getMatches().getMatch(open(context), context.getRequest().getParameter("match"));
    }

    /**
     * @param context The request.
     * @return One page of a leaderboard.
     */

    private MessageResponse handleLeaderboard(ApiContext context) {
        context.getFilters().getChoice("season", seasons);
        OnlineGame game = FilterUtils.readGame(context.getFilters());
        Leaderboard board = Leaderboard.parse(context.getRequest().getParameter("board"), game);
        return context.getPage().cut(services.getLeaderboards().getStandings(open(context), game, board, context.getFilters().get("search")));
    }

    /**
     * @param context The request.
     * @return The player's totals on every board.
     */

    private MessageResponse handleOwnStats(ApiContext context) {
        return services.getLeaderboards().getTotals(open(context), context.getWebSession().account());
    }

    /**
     * @param context The request.
     * @return One page of the player's games.
     */

    private MessageResponse handleOwnMatches(ApiContext context) {
        PageRequest page = context.getPage();
        return page.toResponse(services.getMatches().getMatches(open(context), context.getWebSession().account(), page.getProbe(), page.offset()));
    }

    /**
     * @param context The request.
     * @return What its reader may see.
     */

    private WebViewer open(ApiContext context) {
        return services.getViewers().open(context.getSql(), context.getWebSession());
    }
}
