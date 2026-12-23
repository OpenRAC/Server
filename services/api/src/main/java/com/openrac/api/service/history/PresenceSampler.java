package com.openrac.api.service.history;

import com.openrac.api.model.telemetry.Metric;
import com.openrac.api.model.telemetry.MetricGroup;
import com.openrac.api.system.constants.LiveConstants;
import com.openrac.api.system.constants.TelemetryConstants;
import com.openrac.api.utils.ServerSnapshots;
import com.openrac.common.database.Sql;
import com.openrac.common.database.players.PlayerActivityDao;
import com.openrac.common.database.players.PlayerActivityRow;
import com.openrac.common.net.packets.model.servers.NetworkSnapshot;
import com.openrac.common.net.packets.model.servers.ServerMember;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToLongFunction;

/**
 * Counts who is online in one poll, and what they sent since the poll before.
 */

final class PresenceSampler {
    private static final String HUB = "HUB"; // The region of a player who joined no server.

    private final PlayerActivityDao activity;
    private final MetricBatch batch;
    private final Map<String, ServerMember> previous;
    private final long now;
    private final Map<String, ServerMember> current = new HashMap<>();
    private final Map<Label, Integer> populations = new HashMap<>();
    private final Set<Long> accounts = new HashSet<>();

    /**
     * @param sql The poll's transaction.
     * @param batch Collects the counts.
     * @param previous Every session of the poll before.
     * @param now When this poll happened, in milliseconds since 1970.
     */

    PresenceSampler(Sql sql, MetricBatch batch, Map<String, ServerMember> previous, long now) {
        this.activity = new PlayerActivityDao(sql);
        this.batch = batch;
        this.previous = previous;
        this.now = now;
    }

    /**
     * @param snapshot What the hub said.
     * @return Every session on a server, for the next poll to compare with.
     */

    Map<String, ServerMember> sample(NetworkSnapshot snapshot) {
        for (ServerSnapshot server : snapshot.servers()) sampleServer(TrustService.getRegistration(snapshot, server.id()), server);

        int hubOnly = 0;
        for (ServerMember login : snapshot.logins()) {
            // Joining a server keeps the hub login, so skip those.
            if (!accounts.add(login.account())) continue;

            recordActivity(login);
            countPlayer(login, LiveConstants.LOBBY, HUB);
            hubOnly++;
        }
        int players = current.size() + hubOnly;
        for (Metric metric : List.of(Metric.CONCURRENCY, Metric.PEAK_PLAYERS)) {
            batch.add(metric, MetricGroup.ALL, AnalyticsService.EVERYTHING, players, 1);
            populations.forEach((label, count) -> batch.add(metric, label.group(), label.text(), count, 1));
        }
        return current;
    }

    /**
     * @param registration A name for the server that never repeats.
     * @param server A registered server.
     */

    private void sampleServer(String registration, ServerSnapshot server) {
        Map<String, String> roomGames = ServerSnapshots.getRoomGames(server);
        for (ServerMember member : ServerSnapshots.getMembers(server)) {
            // A lost connection only holds its seat.
            if (member.away()) continue;

            String session = registration + "/" + member.session();
            String game = roomGames.getOrDefault(member.room(), LiveConstants.LOBBY);
            current.put(session, member);
            countPlayer(member, game, server.region());
            countTraffic(member, previous.get(session), server.region(), game);
            // A guest cannot be told from another guest tomorrow.
            if (member.account() <= 0) continue;

            accounts.add(member.account());
            recordActivity(member);
        }
    }

    /**
     * @param member A player.
     * @param game What it plays.
     * @param region Where.
     */

    private void countPlayer(ServerMember member, String game, String region) {
        populations.merge(new Label(MetricGroup.GAME, game), 1, Integer::sum);
        populations.merge(new Label(MetricGroup.REGION, region), 1, Integer::sum);
        populations.merge(new Label(MetricGroup.DISC, member.disc().name()), 1, Integer::sum);
    }

    /**
     * Turns a session's running totals into what it did since the poll before.
     * @param member The session now.
     * @param before The same session then, or null when it is new.
     * @param region Its server's region.
     * @param game What it plays.
     */

    private void countTraffic(ServerMember member, ServerMember before, String region, String game) {
        // A negative round trip means none was measured yet.
        if (member.rtt() >= 0) batch.observe(Metric.RTT, MetricGroup.REGION, region, member.rtt(), 1);

        long datagrams = getIncrease(member, before, ServerMember::udpSends);
        long fallbacks = getIncrease(member, before, ServerMember::tcpFallback);
        if (datagrams + fallbacks > 0) batch.observe(Metric.UDP_FALLBACK_RATE, MetricGroup.REGION, region, fallbacks, datagrams + fallbacks);

        batch.observe(Metric.DISC_MIX, MetricGroup.DISC, member.disc().name(), 1, 1);
        batch.observe(Metric.REGION_MIX, MetricGroup.REGION, region, 1, 1);
        batch.observe(Metric.MOD_SET_MIX, MetricGroup.MOD_SET, member.modSet(), 1, 1);
        batch.observe(Metric.VOICE, MetricGroup.GAME, game, getIncrease(member, before, ServerMember::voice), 1);
        batch.observe(Metric.CHAT, MetricGroup.GAME, game, getIncrease(member, before, ServerMember::chat), 1);
        batch.observe(Metric.PINGS, MetricGroup.GAME, game, getIncrease(member, before, ServerMember::pings), 1);
    }

    /**
     * @param member The session now.
     * @param before The same session then, or null when it is new.
     * @param counter One of its running totals.
     * @return How much it grew. A server that starts over never counts backwards.
     */

    private static long getIncrease(ServerMember member, ServerMember before, ToLongFunction<ServerMember> counter) {
        return Math.max(0, counter.applyAsLong(member) - (before == null ? 0 : counter.applyAsLong(before)));
    }

    /**
     * Remembers what an account played with today, and counts it once a day.
     * @param member A signed-in player.
     */

    private void recordActivity(ServerMember member) {
        long day = now / TelemetryConstants.DAY * TelemetryConstants.DAY;
        PlayerActivityRow seen = new PlayerActivityRow(member.account(), day, member.disc().name(), member.version(), member.modSet(), now, now);
        Long lastSeen = activity.findLastSeen(seen);
        if (lastSeen != null) {
            // Once a minute is exact enough for a long session.
            if (now - lastSeen >= TelemetryConstants.MINUTE) activity.updateLastSeen(seen);
            return;
        }

        long lastDay = activity.findLastDay(member.account());
        // Another disc or mod set later that day is no new visit.
        if (lastDay != day) {
            Metric visit = lastDay < 0 ? Metric.NEW_PLAYERS : Metric.RETURNING_PLAYERS;
            batch.add(visit, MetricGroup.ALL, AnalyticsService.EVERYTHING, 1, 1);
            batch.add(Metric.RETENTION, MetricGroup.ALL, AnalyticsService.EVERYTHING, lastDay == day - TelemetryConstants.DAY ? 1 : 0, 1);
        }
        activity.insert(seen);
    }

    /**
     * One label players are counted under.
     * @param group What the label is.
     * @param text The label.
     */

    private record Label(MetricGroup group, String text) {}
}
