package com.openrac.api.service.network;

import com.openrac.api.model.LiveFeed;
import com.openrac.api.model.message.network.PulseResponse;
import com.openrac.api.model.message.network.TrafficResponse;
import com.openrac.api.net.netty.EventStream;
import com.openrac.api.system.constants.LiveConstants;
import com.openrac.common.net.packets.model.servers.ServerMember;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;
import com.openrac.common.utils.logger.Log;

import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Measures the traffic of a server in this process, but only while someone is watching or metrics are
 * on. A closed page leaves no timer and no observer behind.
 */

public final class TrafficService {
    private static final TrafficResponse SILENCE = new TrafficResponse(List.of(), 0, 0, false, false);

    private final EventStream stream;
    private final NetworkService network;
    private ScheduledExecutorService executor; // Null before the start and after the stop.
    private ScheduledFuture<?> task; // Null while nobody watches.
    private volatile LiveFeed feed; // Null when no server runs in this process.
    private boolean continuous;
    private long sampled;
    private volatile TrafficResponse reading = SILENCE;

    /**
     * @param stream Shows the measurements, and says when someone watches.
     * @param network Counts players and rooms.
     */

    public TrafficService(EventStream stream, NetworkService network) {
        this.stream = stream;
        this.network = network;
        stream.setListener(this::update);
    }

    /**
     * @param executor Runs the measurements.
     * @param feed The server in this process, or null.
     * @param continuous Whether to measure even when nobody watches.
     */

    public synchronized void start(ScheduledExecutorService executor, LiveFeed feed, boolean continuous) {
        this.executor = executor;
        this.feed = feed;
        this.continuous = continuous;
        update();
    }

    /**
     * Stops for good.
     */

    public synchronized void stop() {
        executor = null;
        pause();
    }

    /**
     * Starts or stops measuring, as the audience demands.
     */

    private synchronized void update() {
        // The transport may close readers after the stop.
        if (executor == null) return;

        if (!continuous && !stream.isWatched()) pause();
        else if (task == null) {
            sampled = System.nanoTime();
            task = executor.scheduleWithFixedDelay(this::sample, 0, LiveConstants.TRAFFIC_INTERVAL_MILLIS, TimeUnit.MILLISECONDS);
        }
    }

    /**
     * Stops measuring until someone watches again.
     */

    private void pause() {
        if (task == null) return;

        task.cancel(false);
        task = null;
        if (feed != null) feed.stop();

        reading = SILENCE;
    }

    /**
     * Measures once and shows it. A failure must not end the timer.
     */

    private synchronized void sample() {
        // The last run can overlap a pause.
        if (task == null) return;

        try {
            long now = System.nanoTime();
            if (feed != null) reading = measure(now);
            sampled = now;

            if (stream.isWatched()) stream.publish("PULSE", new PulseResponse(reading, network.isOnline(), network.countPlayers(), network.countRooms(),
                    network.getServers().size()));
        } catch (RuntimeException unavailable) {
            Log.warning("Could not sample game traffic.");
        }
    }

    /**
     * @param now The current time in nanoseconds.
     * @return The traffic since the last measurement, per second.
     */

    private TrafficResponse measure(long now) {
        // Without a reader the server need not even decode chat.
        Consumer<LiveFeed.Line> chat = stream.isChatWatched() ? stream::publishChat : null;
        LiveFeed.Sample sample = feed.sample(chat);
        double scale = (double) TimeUnit.SECONDS.toNanos(1) / Math.max(1, now - sampled);
        return new TrafficResponse(sample.speakers(), Math.round(sample.incoming() * scale), Math.round(sample.outgoing() * scale), true, sample.udp());
    }

    /**
     * @param member A player on a server.
     * @param server The server.
     * @return What the player shares about its machine, or null when it plays in another process.
     */

    LiveFeed.Card getCard(ServerMember member, ServerSnapshot server) {
        return feed == null ? null : feed.card(member, server);
    }

    /**
     * @return The last measurement.
     */

    TrafficResponse getReading() {
        return reading;
    }
}
