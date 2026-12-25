package com.openrac.api.service.web;

import com.openrac.api.database.Storage;
import com.openrac.api.net.hub.HubLink;
import com.openrac.api.service.network.NetworkService;

import java.time.Clock;

/**
 * Builds the website's services once and hands them out.
 */

public final class WebServiceRegistry {
    private final WebRateLimiter limiter;
    private final WebSessionService sessions;
    private final WebRegistrationService registrations;
    private final WebSignInService signIns;
    private final WebLauncherService launchers;
    private final WebConfirmationService confirmations;
    private final WebCredentialService credentials;
    private final WebViewerService viewers;
    private final WebIdentityService identities;
    private final WebServerService servers;
    private final WebLeaderboardService leaderboards;
    private final WebProfileService profiles;
    private final WebSocialService social;
    private final WebAccountService accounts;
    private final WebExportService exports;
    private final WebSanctionService sanctions = new WebSanctionService();
    private final WebClanService clans = new WebClanService();
    private final WebMatchService matches = new WebMatchService();

    /**
     * @param storage The administrative database.
     * @param link The authenticated link to the hub.
     * @param network The hub's current registrations.
     * @param clock Tells the time to everything that expires.
     */

    public WebServiceRegistry(Storage storage, HubLink link, NetworkService network, Clock clock) {
        WebHubService hub = new WebHubService(link, storage);
        WebRecoveryCodeService codes = new WebRecoveryCodeService();
        limiter = new WebRateLimiter(clock);
        sessions = new WebSessionService(storage, clock);
        WebPasswordService passwords = new WebPasswordService(limiter);

        registrations = new WebRegistrationService(storage, hub, limiter, passwords, codes, sessions, clock);
        signIns = new WebSignInService(storage, hub, limiter, passwords, sessions);
        launchers = new WebLauncherService(hub, sessions, clock);
        confirmations = new WebConfirmationService(storage, limiter, passwords, sessions, clock);
        credentials = new WebCredentialService(storage, hub, limiter, passwords, codes, confirmations, sessions);

        viewers = new WebViewerService(hub, new WebGameService(storage));
        identities = new WebIdentityService(storage, hub, viewers, sessions, confirmations);
        servers = new WebServerService(network, clans);
        leaderboards = new WebLeaderboardService(clans);
        profiles = new WebProfileService(leaderboards, matches, clans);
        social = new WebSocialService(hub, clans);
        accounts = new WebAccountService(sanctions);
        exports = new WebExportService(accounts, leaderboards, social, matches, sessions, sanctions);
    }

    /**
     * @return The allowances shared by every sign-in and confirmation.
     */

    public WebRateLimiter getLimiter() {
        return limiter;
    }

    /**
     * @return The service that issues, finds and ends website sessions.
     */

    public WebSessionService getSessions() {
        return sessions;
    }

    /**
     * @return The service that hands out puzzles and reserves names.
     */

    public WebRegistrationService getRegistrations() {
        return registrations;
    }

    /**
     * @return The service that signs players in by password.
     */

    public WebSignInService getSignIns() {
        return signIns;
    }

    /**
     * @return The service that signs players in through their launcher.
     */

    public WebLauncherService getLaunchers() {
        return launchers;
    }

    /**
     * @return The service that checks who is asking before a sensitive change.
     */

    public WebConfirmationService getConfirmations() {
        return confirmations;
    }

    /**
     * @return The service that changes passwords and recovery codes.
     */

    public WebCredentialService getCredentials() {
        return credentials;
    }

    /**
     * @return The service that opens what one request may read.
     */

    public WebViewerService getViewers() {
        return viewers;
    }

    /**
     * @return The service that renames and deletes accounts.
     */

    public WebIdentityService getIdentities() {
        return identities;
    }

    /**
     * @return The service that lists the game servers.
     */

    public WebServerService getServers() {
        return servers;
    }

    /**
     * @return The service that ranks the players who share their results.
     */

    public WebLeaderboardService getLeaderboards() {
        return leaderboards;
    }

    /**
     * @return The service that builds public profiles.
     */

    public WebProfileService getProfiles() {
        return profiles;
    }

    /**
     * @return The service that handles friends and blocks.
     */

    public WebSocialService getSocial() {
        return social;
    }

    /**
     * @return The service that reads and changes the player's own account.
     */

    public WebAccountService getAccounts() {
        return accounts;
    }

    /**
     * @return The service that collects everything held about a player.
     */

    public WebExportService getExports() {
        return exports;
    }

    /**
     * @return The service that shows a player's bans and mutes, and takes appeals.
     */

    public WebSanctionService getSanctions() {
        return sanctions;
    }

    /**
     * @return The service that reads clans.
     */

    public WebClanService getClans() {
        return clans;
    }

    /**
     * @return The service that reads match history.
     */

    public WebMatchService getMatches() {
        return matches;
    }
}
