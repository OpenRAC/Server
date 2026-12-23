package com.openrac.api.service.history;

import com.openrac.api.database.Storage;
import com.openrac.api.system.constants.TelemetryConstants;
import com.openrac.common.database.Sql;
import com.openrac.common.database.players.PlayerActivityDao;
import com.openrac.common.database.telemetry.MetricDao;
import com.openrac.common.database.telemetry.TelemetryCursorDao;
import com.openrac.common.database.telemetry.TelemetryCursorRow;
import com.openrac.common.database.telemetry.TelemetryEventDao;
import com.openrac.common.database.telemetry.TrustDao;
import com.openrac.common.net.packets.model.servers.NetworkSnapshot;
import com.openrac.common.net.packets.model.servers.ServerMember;

import java.util.HashMap;
import java.util.Map;

/**
 * Turns each poll of the hub into history and metrics. A poll is stored whole or not at all, so
 * none of its events is lost or counted twice.
 */

public final class TelemetryService {
    private final Storage storage;
    private final TrustService trust;
    private final long retention;

    private Map<String, ServerMember> previous = new HashMap<>();
    private long rolledUp = -1; // The minute of the last roll-up, none at first.

    /**
     * @param storage Holds the history.
     * @param trust Weighs what players claim.
     */

    public TelemetryService(Storage storage, TrustService trust) {
        this(storage, trust, TelemetryConstants.RETENTION_DAYS);
    }

    /**
     * @param storage Holds the history.
     * @param trust Weighs what players claim.
     * @param days How long to keep it.
     */

    TelemetryService(Storage storage, TrustService trust, int days) {
        // A typing error must not delete the history.
        if (days < 1 || days > TelemetryConstants.MAX_RETENTION_DAYS) throw new IllegalArgumentException("Invalid telemetry retention.");

        this.storage = storage;
        this.trust = trust;
        this.retention = days * TelemetryConstants.DAY;
    }

    /**
     * @return The last event that was stored, and the run of the hub that numbered it.
     */

    public TelemetryCursorRow getCursor() {
        return new TelemetryCursorDao(storage.getSql()).find();
    }

    /**
     * @param snapshot What the hub said, with every event since the last poll.
     * @param now When, in milliseconds since 1970.
     */

    public void record(NetworkSnapshot snapshot, long now) {
        long minute = now / TelemetryConstants.MINUTE * TelemetryConstants.MINUTE;
        previous = storage.getSql().compute(sql -> {
            MetricBatch batch = new MetricBatch();
            Map<String, ServerMember> current = new PresenceSampler(sql, batch, previous, now).sample(snapshot);
            new EventRecorder(sql, batch, trust, now).record(snapshot);
            // The cursor moves together with the events it covers.
            if (!snapshot.events().isEmpty())
                new TelemetryCursorDao(sql).update(new TelemetryCursorRow(snapshot.boot(), snapshot.events().getLast().sequence()));

            batch.store(new MetricDao(sql), minute);
            if (minute != rolledUp) rollUp(sql, minute);
            return current;
        });
        rolledUp = minute;
    }

    /**
     * Sums minutes into hours, and deletes what is too old.
     * @param sql The poll's transaction.
     * @param now The current minute, in milliseconds since 1970.
     */

    void rollUp(Sql sql, long now) {
        MetricDao metrics = new MetricDao(sql);
        metrics.rollUp(now);
        long oldest = now - retention;
        metrics.deleteBefore(oldest);
        new TelemetryEventDao(sql).deleteBefore(oldest);
        new TrustDao(sql).deleteBefore(oldest);
        new PlayerActivityDao(sql).deleteBefore(oldest);
    }
}
