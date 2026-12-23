package com.openrac.api.service.web;

import com.openrac.api.model.auth.WebSession;
import com.openrac.api.model.message.web.WebExportResponse;
import com.openrac.common.database.audit.AuditDao;
import com.openrac.common.database.audit.AuditRow;

/**
 * Collects everything the website keeps about a player.
 */

public final class WebExportService {
    private static final String EXPORT_ACTION = "WEB_EXPORT";
    private final WebAccountService accounts;
    private final WebLeaderboardService leaderboards;
    private final WebSocialService social;
    private final WebMatchService matches;
    private final WebSessionService sessions;
    private final WebSanctionService sanctions;

    /**
     * @param accounts Reads the account.
     * @param leaderboards Adds up the totals.
     * @param social Reads friends, blocks, devices and the clan.
     * @param matches Reads the games.
     * @param sessions Reads the signed-in browsers.
     * @param sanctions Reads the bans and mutes.
     */

    public WebExportService(WebAccountService accounts, WebLeaderboardService leaderboards, WebSocialService social, WebMatchService matches,
                            WebSessionService sessions, WebSanctionService sanctions) {
        this.accounts = accounts;
        this.leaderboards = leaderboards;
        this.social = social;
        this.matches = matches;
        this.sessions = sessions;
        this.sanctions = sanctions;
    }

    /**
     * @param viewer The signed-in player.
     * @param session Its session.
     * @param ip The player's address, for the audit.
     * @return Every record, without passwords, codes or tokens.
     */

    public WebExportResponse export(WebViewer viewer, WebSession session, String ip) {
        long accountId = viewer.getAccountId();
        String actor = Long.toString(accountId);
        new AuditDao(viewer.getSql()).insert(new AuditRow(actor, EXPORT_ACTION, actor, "", AuditRow.OK, ip));

        return new WebExportResponse(accounts.getAccount(viewer), leaderboards.getTotals(viewer, accountId), social.getMembership(viewer),
                social.getFriends(viewer), social.getBlocks(viewer), matches.getMatches(viewer, accountId, Integer.MAX_VALUE, 0),
                social.getDevices(viewer), sessions.getSessions(viewer.getSql(), session), sanctions.getSanctions(viewer));
    }
}
