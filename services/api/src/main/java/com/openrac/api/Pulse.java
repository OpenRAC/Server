package com.openrac.api;

import com.openrac.net.packets.model.Admin;
import com.openrac.utils.logger.Log;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;

/** One sampler shared by open pages and the optional Prometheus exporter. */

final class Pulse {
    private final LongAdder drops = new LongAdder();
    private final LongAdder flags = new LongAdder();
    private final Dashboard dashboard;
    private ScheduledExecutorService executor;
    private ScheduledFuture<?> task;
    private LiveFeed feed;
    private long last;
    private boolean metrics;
    private volatile Reading reading = new Reading(List.of(), 0, 0, false, false);

    Pulse(Dashboard dashboard) {
        this.dashboard = dashboard;
    }

    /** Start continuous measurement only when the operator explicitly requested metrics. */

    synchronized void configure(ScheduledExecutorService executor, LiveFeed feed, boolean metrics) {
        this.executor = executor;
        this.feed = feed;
        this.metrics = metrics;
        update();
    }

    /** A closed tab must leave no timer, traffic observer or transcript behind. */

    synchronized void update() {
        if (executor == null) return;

        if (!metrics && !dashboard.watching()) pause();
        else if (task == null) {
            last = System.nanoTime();
            task = executor.scheduleWithFixedDelay(this::sample, 0, 500, TimeUnit.MILLISECONDS);
        }
    }

    /** Stop even continuous measurement when the API shuts down. */

    synchronized void stop() {
        executor = null;
        pause();
    }

    private void pause() {
        if (task == null) return;

        task.cancel(false);
        task = null;
        if (feed != null) feed.stop();

        reading = new Reading(List.of(), 0, 0, false, false);
    }

    /** Isolate the optional display from the control-plane poller. */

    private synchronized void sample() {
        if (task == null) return;

        try {
            long now = System.nanoTime();
            if (feed != null) {
                Consumer<LiveFeed.Line> messages = dashboard.watchingChat() ? dashboard::chat : null;
                LiveFeed.Sample sample = feed.sample(messages);
                double scale = 1_000_000_000.0 / Math.max(1, now - last);
                reading = new Reading(sample.speakers(), Math.round(sample.incoming() * scale), Math.round(sample.outgoing() * scale), true, sample.udp());
            }
            last = now;
            if (dashboard.watching()) dashboard.pulse(reading);
        } catch (RuntimeException unavailable) {
            Log.warning("Could not sample game traffic.");
        }
    }

    /** Project only the matching player card without expanding the hub wire. */

    void card(Map<String, Object> target, Admin.Member member, Admin.Server server) {
        if (feed == null) return;

        LiveFeed.Card card = feed.card(member, server);
        if (card == null) return;

        target.put("platform", card.platform());
        target.put("input", card.input());
    }

    /** Count committed events once. Snapshot totals would shrink as players leave. */

    void record(Admin.Event event) {
        if (!metrics) return;

        if (event.type() == Admin.Kind.REFUSAL || event.type() == Admin.Kind.MOD_REFUSAL) drops.add(event.count());
        if (!FairPlay.source(event).isEmpty()) flags.increment();
    }

    /** @return The optional exporter setting. */

    boolean enabled() {
        return metrics;
    }

    /** @return Stable series without any user-controlled labels or identifiers. */

    String prometheus(int players, int games, boolean online) {
        Reading current = reading;
        StringBuilder text = new StringBuilder();
        metric(text, "hub_up", online ? 1 : 0);
        metric(text, "players", players);
        metric(text, "games", games);
        metric(text, "drops_total", drops.sum());
        metric(text, "flags_total", flags.sum());
        metric(text, "local_feed_up", current.local ? 1 : 0);
        if (current.local) {
            metric(text, "speakers", current.speakers.size());
            metric(text, "udp_measured", current.udp ? 1 : 0);
            metric(text, "incoming_bytes_per_second", current.incoming);
            metric(text, "outgoing_bytes_per_second", current.outgoing);
        }
        return text.toString();
    }

    /** Prometheus text 0.0.4 uses LF even on Windows. */

    private static void metric(StringBuilder text, String name, long value) {
        String type = name.endsWith("_total") ? "counter" : "gauge";
        text.append("# TYPE openrac_").append(name).append(' ').append(type).append('\n');
        text.append("openrac_").append(name).append(' ').append(value).append('\n');
    }

    /** No voice content reaches the API. */

    record Reading(List<String> speakers, long incoming, long outgoing, boolean local, boolean udp) {}
}
