package com.openrac.api.service.network;

import com.openrac.api.model.message.network.ServerResponse;
import com.openrac.api.utils.ServerSnapshots;
import com.openrac.api.utils.TimeUtils;
import com.openrac.common.net.packets.model.servers.ServerMember;
import com.openrac.common.net.packets.model.servers.ServerReport;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;
import com.openrac.common.system.constants.AdminConstants;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Shows the registered servers, and how well their players' connections hold.
 */

public final class ServerService {
    private final NetworkService network;

    /**
     * @param network What the hub last said.
     */

    public ServerService(NetworkService network) {
        this.network = network;
    }

    /**
     * @return Every registered server.
     */

    public List<ServerResponse> getServers() {
        network.requireOnline();
        return network.getServers().stream().map(ServerService::describe).toList();
    }

    /**
     * @param id A server's registration.
     * @return The server.
     */

    public ServerResponse getServer(long id) {
        return describe(network.getServer(id));
    }

    /**
     * @param server A registered server.
     * @return It as staff see it.
     */

    private static ServerResponse describe(ServerSnapshot server) {
        ServerReport report = server.report();
        List<ServerMember> members = ServerSnapshots.getMembers(server);
        long datagrams = members.stream().mapToLong(ServerMember::udpSends).sum();
        long fallbacks = members.stream().mapToLong(ServerMember::tcpFallback).sum();
        // A server without traffic has no share, not half of one.
        double fallbackRate = fallbacks / Math.max(1.0, (double) fallbacks + datagrams);

        return new ServerResponse(server.id(), server.name(), server.region(), server.host(), server.port(), server.version(), server.capabilities(),
                server.official(), server.getScope(), ServerSnapshots.hasCapability(server, AdminConstants.ACTIONS), server.players(), server.rooms(),
                report == null ? null : TimeUtils.toIso(server.lastReport()), report == null ? null : report.uptime(),
                report == null ? null : report.load(), report == null ? null : report.draining(), measureRoundTrips(members), datagrams, fallbacks,
                fallbackRate, countRefusals(members));
    }

    /**
     * @param members The server's players.
     * @return How far away they are. A negative round trip means none was measured yet.
     */

    private static ServerResponse.RoundTrips measureRoundTrips(List<ServerMember> members) {
        List<Integer> samples = members.stream().map(ServerMember::rtt).filter(trip -> trip >= 0).sorted().toList();
        return new ServerResponse.RoundTrips(samples.size(), getPercentile(samples, 50), getPercentile(samples, 95), getPercentile(samples, 99));
    }

    /**
     * @param samples Round trips, the shortest first.
     * @param percentile A percentage.
     * @return What that share of them stays under, or -1 without samples.
     */

    private static int getPercentile(List<Integer> samples, int percentile) {
        return samples.isEmpty() ? -1 : samples.get((samples.size() * percentile - 1) / 100);
    }

    /**
     * @param members The server's players.
     * @return How many messages it refused, by reason.
     */

    private static Map<String, Long> countRefusals(List<ServerMember> members) {
        Map<String, Long> refusals = new HashMap<>();
        for (ServerMember member : members) member.drops().forEach((reason, count) -> refusals.merge(reason, count, Long::sum));

        return refusals;
    }
}
