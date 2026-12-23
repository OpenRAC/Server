package com.openrac.api.service.history;

import com.openrac.api.database.Storage;
import com.openrac.api.net.hub.HubLink;
import com.openrac.api.service.network.EventService;
import com.openrac.api.service.network.NetworkServiceRegistry;

/**
 * Builds the services that keep what happened, and read it back.
 */

public final class HistoryServiceRegistry {
    private final TrustService trust;
    private final TelemetryService telemetry;
    private final AnalyticsService analytics = new AnalyticsService();
    private final FairPlayService fairPlay;
    private final MatchService matches;
    private final ResultService results;
    private final RankingService rankings;
    private final PlayerService players;
    private final ProfileService profiles;

    /**
     * @param storage The administrative database.
     * @param hub The authenticated link to the hub.
     * @param network Adds what is still going on.
     */

    public HistoryServiceRegistry(Storage storage, HubLink hub, NetworkServiceRegistry network) {
        EventService events = network.getEvents();
        trust = new TrustService(hub);
        telemetry = new TelemetryService(storage, trust);
        fairPlay = new FairPlayService(storage, events, trust);
        matches = new MatchService(storage, events);
        results = new ResultService(storage);
        rankings = new RankingService(storage);
        players = new PlayerService(storage);
        profiles = new ProfileService(storage, network.getSessions(), events, matches);
    }

    /**
     * @return The service that scores players by the claims staff confirmed.
     */

    public TrustService getTrust() {
        return trust;
    }

    /**
     * @return The service that stores each poll of the hub.
     */

    public TelemetryService getTelemetry() {
        return telemetry;
    }

    /**
     * @return The service that draws the measurements over time.
     */

    public AnalyticsService getAnalytics() {
        return analytics;
    }

    /**
     * @return The service that reviews suspicions.
     */

    public FairPlayService getFairPlay() {
        return fairPlay;
    }

    /**
     * @return The service that lists finished matches.
     */

    public MatchService getMatches() {
        return matches;
    }

    /**
     * @return The service that reads signed results.
     */

    public ResultService getResults() {
        return results;
    }

    /**
     * @return The service that ranks players by signed results.
     */

    public RankingService getRankings() {
        return rankings;
    }

    /**
     * @return The service that finds players.
     */

    public PlayerService getPlayers() {
        return players;
    }

    /**
     * @return The service that collects everything about one player.
     */

    public ProfileService getProfiles() {
        return profiles;
    }
}
