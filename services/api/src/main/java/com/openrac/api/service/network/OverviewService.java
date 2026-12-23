package com.openrac.api.service.network;

import com.openrac.api.model.message.network.OverviewResponse;
import com.openrac.api.system.constants.LiveConstants;
import com.openrac.api.utils.GameNames;
import com.openrac.common.database.Sql;
import com.openrac.common.database.telemetry.TelemetryEventDao;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.model.servers.NetworkSnapshot;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Sums the network up for the first page staff see.
 */

public final class OverviewService {
    private final NetworkService network;
    private final PolicyService policy;

    /**
     * @param network What the hub last said.
     * @param policy Knows whether the hub works with older rules.
     */

    public OverviewService(NetworkService network, PolicyService policy) {
        this.network = network;
        this.policy = policy;
    }

    /**
     * @param sql The request's transaction.
     * @return The network at a glance, also while the hub is unreachable.
     */

    public OverviewResponse getOverview(Sql sql) {
        NetworkSnapshot snapshot = network.getSnapshot();
        Population population = new Population(snapshot);
        long errors = new TelemetryEventDao(sql).countErrors(System.currentTimeMillis() - LiveConstants.ERROR_WINDOW.toMillis());
        Map<String, Integer> games = population.getGames();
        Map<String, Integer> discs = population.getDiscs();

        return new OverviewResponse(games.values().stream().mapToInt(Integer::intValue).sum(), games, discs,
                new OverviewResponse.Names(findNames(games.keySet(), GameNames::getGameName), findNames(discs.keySet(), GameNames::getDiscName)),
                population.getRoomStates(), population.getRoomStates().getOrDefault(MatchState.STARTED.name(), 0), snapshot.servers().size(),
                network.countMissingServers(), network.isOnline() ? "UP" : "DOWN", (double) errors / LiveConstants.ERROR_WINDOW.toMinutes(),
                findAlerts(snapshot.servers(), errors));
    }

    /**
     * @param servers The registered servers.
     * @param errors How many errors there were lately.
     * @return What needs a look, the most urgent first.
     */

    private List<String> findAlerts(List<ServerSnapshot> servers, long errors) {
        List<String> alerts = new ArrayList<>();
        if (!network.isOnline()) alerts.add("HUB_DOWN");
        if (policy.isPending()) alerts.add("POLICY_PENDING");
        if (network.countMissingServers() > 0) alerts.add("SERVER_DOWN");

        long stale = System.currentTimeMillis() - LiveConstants.STALE_REPORT;
        servers.stream().filter(server -> server.lastReport() < stale).forEach(server -> alerts.add("STALE_REPORT_" + server.id()));

        if (errors > 0) alerts.add("RECENT_ERRORS");
        return alerts;
    }

    /**
     * @param codes The codes an answer uses.
     * @param namer Names one code.
     * @return Each code's name.
     */

    private static Map<String, String> findNames(Set<String> codes, UnaryOperator<String> namer) {
        Map<String, String> names = new HashMap<>();
        codes.forEach(code -> names.put(code, namer.apply(code)));
        return names;
    }
}
