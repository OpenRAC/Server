package com.openrac.api.worker;

import com.openrac.api.database.Storage;
import com.openrac.api.model.message.network.ServerEventResponse;
import com.openrac.api.net.hub.HubLink;
import com.openrac.api.net.netty.EventStream;
import com.openrac.api.service.ServiceRegistry;
import com.openrac.api.service.history.TelemetryService;
import com.openrac.api.service.history.TrustService;
import com.openrac.api.service.moderation.GameActionService;
import com.openrac.api.service.network.EventService;
import com.openrac.api.service.network.MetricsService;
import com.openrac.api.service.network.NetworkService;
import com.openrac.api.service.network.PolicyService;
import com.openrac.api.system.constants.LiveConstants;
import com.openrac.common.database.telemetry.TelemetryCursorRow;
import com.openrac.common.net.packets.model.admin.AdminAction;
import com.openrac.common.net.packets.model.admin.AdminCommand;
import com.openrac.common.net.packets.model.events.EventEntry;
import com.openrac.common.net.packets.model.moderation.ActionSubmission;
import com.openrac.common.net.packets.model.moderation.GameAction;
import com.openrac.common.net.packets.model.moderation.GameOperation;
import com.openrac.common.net.packets.model.servers.NetworkSnapshot;
import com.openrac.common.utils.logger.Log;

import java.util.Set;

/**
 * Follows the hub: every two seconds it fetches the network's state and events, decides what players
 * asked for, stores the history and passes the news on.
 */

public final class NetworkWorker implements Runnable {
    private static final Set<GameOperation> passing = Set.of(GameOperation.REPORT, GameOperation.KICK, GameOperation.LOCAL_AUDIT); // These change no rule.

    private final Storage storage;
    private final HubLink hub;
    private final NetworkService network;
    private final PolicyService policy;
    private final GameActionService actions;
    private final TelemetryService telemetry;
    private final TrustService trust;
    private final MetricsService metrics;
    private final EventStream stream;

    private String boot; // The hub run the cursor counts in, null before the first poll.
    private long cursor; // The last event already stored.
    private long nextSweep;
    private long nextScores;

    /**
     * @param services Everything that wants to hear from the hub.
     */

    public NetworkWorker(ServiceRegistry services) {
        storage = services.getStorage();
        hub = services.getHub();
        network = services.getNetworkServices().getState();
        policy = services.getNetworkServices().getPolicy();
        actions = services.getModerationServices().getGameActions();
        telemetry = services.getHistoryServices().getTelemetry();
        trust = services.getHistoryServices().getTrust();
        metrics = services.getNetworkServices().getMetrics();
        stream = services.getNetworkServices().getStream();
    }

    /**
     * Polls once. A failure must not end the schedule, and the next poll asks for the same events.
     */

    @Override
    public void run() {
        try {
            sweep(System.currentTimeMillis());
            NetworkSnapshot snapshot = fetch();
            long now = System.currentTimeMillis();
            network.setSnapshot(snapshot, now);
            decideActions(snapshot, now);
            policy.refreshIfNeeded(now);
            network.updateOutages();
            telemetry.record(snapshot, now);
            snapshot.events().forEach(this::publish);
            publishScores(snapshot, now);
        } catch (RuntimeException failure) {
            // Once is enough while the hub stays away.
            if (network.isConnected()) Log.warning("Admin polling interrupted. Check the hub link and database.");

            network.disconnect();
            policy.requestRefresh();
        }
    }

    /**
     * Deletes old reports now and then, and sends the rules again in case a server missed them.
     * @param now The current time in milliseconds.
     */

    private void sweep(long now) {
        if (now < nextSweep) return;

        actions.deleteExpired(storage.getSql(), now);
        nextSweep = now + LiveConstants.SWEEP_INTERVAL;
        policy.requestRefresh();
    }

    /**
     * @return The network right now, with every event that was not stored yet.
     */

    private NetworkSnapshot fetch() {
        // The last run may have ended anywhere.
        if (boot == null) {
            TelemetryCursorRow stored = telemetry.getCursor();
            boot = stored.boot();
            cursor = stored.sequence();
        }

        NetworkSnapshot snapshot = hub.snapshot(cursor);
        if (boot.equals(snapshot.boot())) return snapshot;

        // A restarted hub counts its events and servers from the start.
        if (cursor > 0) snapshot = hub.snapshot(0);

        cursor = 0;
        boot = snapshot.boot();
        policy.requestRefresh();
        storage.refresh();
        network.forgetServers();
        return snapshot;
    }

    /**
     * @param snapshot The hub's answer, with what players asked for in the game.
     * @param now When it arrived.
     */

    private void decideActions(NetworkSnapshot snapshot, long now) {
        // An older hub sends none.
        if (snapshot.actions() == null) return;

        for (ActionSubmission submission : snapshot.actions()) {
            GameAction action = submission.action();
            String result = actions.accept(storage.getSql(), submission, now);
            if (result.equals(GameActionService.ACCEPTED) && !passing.contains(action.operation())) policy.requestRefresh();

            hub.execute(new AdminCommand(0, AdminAction.GAME_RESULT, submission.server(), action.id(), action.session(), result, null));
        }
    }

    /**
     * @param entry An event that is stored by now.
     */

    private void publish(EventEntry entry) {
        cursor = entry.sequence();
        metrics.record(entry.event());
        stream.publish(entry.event().type().name(), new ServerEventResponse(entry.server(), EventService.describe(entry.event())));
    }

    /**
     * @param snapshot The hub's answer.
     * @param now When it arrived.
     */

    private void publishScores(NetworkSnapshot snapshot, long now) {
        if (now < nextScores) return;

        nextScores = now + LiveConstants.TRUST_INTERVAL;
        trust.publish(storage.getSql(), snapshot, now);
    }
}
