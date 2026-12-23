package com.openrac.api.service.history;

import com.openrac.api.model.telemetry.Metric;
import com.openrac.api.model.telemetry.MetricGroup;
import com.openrac.api.model.telemetry.Verdict;
import com.openrac.api.system.constants.TelemetryConstants;
import com.openrac.api.utils.JsonUtils;
import com.openrac.common.database.Sql;
import com.openrac.common.database.history.ObservedMatchDao;
import com.openrac.common.database.history.ObservedMatchRow;
import com.openrac.common.database.telemetry.TelemetryEventDao;
import com.openrac.common.database.telemetry.TelemetryEventRow;
import com.openrac.common.database.telemetry.TrustDao;
import com.openrac.common.model.fairplay.Evidence;
import com.openrac.common.net.packets.model.events.CompletedMatch;
import com.openrac.common.net.packets.model.events.EventEntry;
import com.openrac.common.net.packets.model.events.EventKind;
import com.openrac.common.net.packets.model.events.MatchParticipant;
import com.openrac.common.net.packets.model.events.ServerEvent;
import com.openrac.common.net.packets.model.servers.NetworkSnapshot;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;

import java.time.Duration;

/**
 * Stores one poll's events and counts them.
 */

final class EventRecorder {
    private final Sql sql;
    private final MetricBatch batch;
    private final TrustService trust;
    private final long now;

    /**
     * @param sql The poll's transaction.
     * @param batch Collects the counts.
     * @param trust Weighs what players claim.
     * @param now When the poll happened, in milliseconds since 1970.
     */

    EventRecorder(Sql sql, MetricBatch batch, TrustService trust, long now) {
        this.sql = sql;
        this.batch = batch;
        this.trust = trust;
        this.now = now;
    }

    /**
     * @param snapshot What the hub said.
     */

    void record(NetworkSnapshot snapshot) {
        for (EventEntry entry : snapshot.events()) {
            ServerEvent event = entry.event();
            // A wrong clock cannot move evidence out of its retention time.
            long time = Math.clamp(event.time(), now - TelemetryConstants.MINUTE, now);
            String registration = TrustService.getRegistration(snapshot, entry.server());
            store(registration, entry.server(), event, time);
            count(event);
            if (event.type() == EventKind.REFUSAL || event.type() == EventKind.MOD_REFUSAL) raiseSuspicion(registration, entry.server(), event, time);
            if (event.match() != null) storeMatch(snapshot, entry, time);
        }
    }

    /**
     * @param registration A name for the server that never repeats.
     * @param server The server's registration.
     * @param event What it reported.
     * @param time When it happened.
     */

    private void store(String registration, int server, ServerEvent event, long time) {
        // Only finished matches count towards a player's record.
        if (event.match() != null) {
            TrustDao records = new TrustDao(sql);
            event.match().players().stream().map(MatchParticipant::account).filter(account -> account > 0).distinct()
                    .forEach(account -> records.insertMatch(registration, account, time));
        }
        Evidence evidence = event.evidence();
        boolean claim = evidence != null && evidence.mask() != 0;
        new TelemetryEventDao(sql).insert(new TelemetryEventRow(0, time, server, registration, event.room(), event.account(), event.session(),
                event.type().name(), event.reason(), event.channel(), event.count(), event.round(), TrustService.getSource(event),
                evidence == null ? null : JsonUtils.toJson(evidence), evidence == null ? 0 : evidence.reporter(),
                trust.weigh(sql, registration, evidence, time), claim ? Verdict.PENDING : Verdict.OBSERVED, event.resultId()));
    }

    /**
     * @param event What a server reported. Joins and the like only appear in a room's history.
     */

    private void count(ServerEvent event) {
        switch (event.type()) {
            case REFUSAL, MOD_REFUSAL -> {
                countReason(Metric.REFUSALS, event);
                batch.add(Metric.REFUSALS, MetricGroup.CHANNEL, event.channel(), event.count(), 1);
            }
            case INTEGRITY -> {
                // Missing and split answers accuse nobody.
                if (event.reason().equals(AnalyticsService.MISMATCH)) countReason(Metric.INTEGRITY_FAILURES, event);
            }
            case HOST_MIGRATION -> countReason(Metric.HOST_MIGRATIONS, event);
            case OFFLINE_CONVERSION -> countReason(Metric.OFFLINE_CONVERSIONS, event);
            case DISCONNECT -> countReason(Metric.DISCONNECTS, event);
            case CRASH -> countReason(Metric.CRASHES, event);
            default -> {}
        }
    }

    /**
     * @param metric What to count it as.
     * @param event What a server reported.
     */

    private void countReason(Metric metric, ServerEvent event) {
        batch.observe(metric, MetricGroup.REASON, event.reason(), event.count(), 1);
    }

    /**
     * Adds one suspicion when an account is refused too often within a few minutes.
     * @param registration A name for the server that never repeats.
     * @param server The server's registration.
     * @param refusal The refusal just stored.
     * @param time When it happened.
     */

    private void raiseSuspicion(String registration, int server, ServerEvent refusal, long time) {
        // Guests cannot be told apart, so their refusals add up to nothing.
        if (refusal.account() == 0) return;

        long refusals = new TelemetryEventDao(sql).countRefusals(registration, refusal.account(), now - TelemetryConstants.REFUSAL_WINDOW);
        boolean crossed = refusals >= TelemetryConstants.REFUSAL_LIMIT && refusals - refusal.count() < TelemetryConstants.REFUSAL_LIMIT;
        // Every further refusal would repeat the same suspicion.
        if (crossed) store(registration, server, new ServerEvent(EventKind.SUSPICIOUS, refusal.room(), refusal.account(), refusal.session(),
                "REPEATED_REFUSALS", refusal.channel(), refusals, 0, time), time);
    }

    /**
     * Keeps a finished match, also when its server sends no scoreboard.
     * @param snapshot What the hub said.
     * @param entry The event that ended it.
     * @param ended When it ended.
     */

    private void storeMatch(NetworkSnapshot snapshot, EventEntry entry, long ended) {
        CompletedMatch match = entry.event().match();
        ServerSnapshot server = snapshot.servers().stream().filter(candidate -> candidate.id() == entry.server()).findFirst().orElse(null);
        // The server may have left right after the match.
        String name = server == null ? "" : server.name();
        String region = server == null ? "" : server.region();
        new ObservedMatchDao(sql).insert(new ObservedMatchRow(0, entry.server(), name, region, entry.event().room(), match.game(), match.map(),
                match.mode(), ended - match.durationMillis(), ended, JsonUtils.toJson(match.players())));
        countMatch(Metric.MATCHES, match, 1);
        countMatch(Metric.MATCH_LENGTH, match, Duration.ofMillis(match.durationMillis()).toSeconds());
    }

    /**
     * @param metric What to count.
     * @param match A finished match.
     * @param value How much it adds.
     */

    private void countMatch(Metric metric, CompletedMatch match, long value) {
        batch.observe(metric, MetricGroup.GAME, match.game(), value, 1);
        batch.add(metric, MetricGroup.MAP, Integer.toString(match.map()), value, 1);
        batch.add(metric, MetricGroup.MODE, Integer.toString(match.mode()), value, 1);
    }
}
