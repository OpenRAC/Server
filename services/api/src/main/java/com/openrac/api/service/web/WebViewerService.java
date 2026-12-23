package com.openrac.api.service.web;

import com.openrac.api.model.auth.WebSession;
import com.openrac.common.database.Sql;

/**
 * Opens the reader's view of the website, one per request.
 */

public final class WebViewerService {
    private final WebHubService hub;
    private final WebGameService games;

    /**
     * @param hub Reads friendships and clans.
     * @param games Opens the game history.
     */

    public WebViewerService(WebHubService hub, WebGameService games) {
        this.hub = hub;
        this.games = games;
    }

    /**
     * @param sql The request's transaction.
     * @param session The player's session, or a visitor's.
     * @return What that person may read.
     */

    public WebViewer open(Sql sql, WebSession session) {
        return new WebViewer(sql, hub, games, session.account());
    }
}
