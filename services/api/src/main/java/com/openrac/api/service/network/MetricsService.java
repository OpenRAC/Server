package com.openrac.api.service.network;

import com.openrac.api.model.message.network.TrafficResponse;
import com.openrac.api.service.history.TrustService;
import com.openrac.common.net.packets.model.events.EventKind;
import com.openrac.common.net.packets.model.events.ServerEvent;

import java.util.concurrent.atomic.LongAdder;

/**
 * Numbers for a Prometheus scraper, when the host asks for them. None names a player.
 */

public final class MetricsService {
    private static final String PREFIX = "openrac_";
    private static final String COUNTER_SUFFIX = "_total";

    private final NetworkService network;
    private final TrafficService traffic;
    private final LongAdder drops = new LongAdder();
    private final LongAdder flags = new LongAdder();
    private volatile boolean enabled;

    /**
     * @param network Counts players and rooms.
     * @param traffic Measures a server in this process.
     */

    public MetricsService(NetworkService network, TrafficService traffic) {
        this.network = network;
        this.traffic = traffic;
    }

    /**
     * Counts a stored event. Totals of the players online would shrink as they leave.
     * @param event What happened.
     */

    public void record(ServerEvent event) {
        if (!enabled) return;

        if (event.type() == EventKind.REFUSAL || event.type() == EventKind.MOD_REFUSAL) drops.add(event.count());
        if (!TrustService.getSource(event).isEmpty()) flags.increment();
    }

    /**
     * @return Every number, in the scraper's text format.
     */

    public String describe() {
        TrafficResponse reading = traffic.getReading();
        StringBuilder text = new StringBuilder();
        append(text, "hub_up", network.isOnline() ? 1 : 0);
        append(text, "players", network.countPlayers());
        append(text, "games", network.countRooms());
        append(text, "drops_total", drops.sum());
        append(text, "flags_total", flags.sum());
        append(text, "local_feed_up", reading.local() ? 1 : 0);
        // Zeros would claim a silent server where none runs.
        if (reading.local()) {
            append(text, "speakers", reading.speakers().size());
            append(text, "udp_measured", reading.udp() ? 1 : 0);
            append(text, "incoming_bytes_per_second", reading.incoming());
            append(text, "outgoing_bytes_per_second", reading.outgoing());
        }
        return text.toString();
    }

    /**
     * @param text Where the number goes.
     * @param name What it counts.
     * @param value The number.
     */

    private static void append(StringBuilder text, String name, long value) {
        // Only a counter's name ends like this.
        String type = name.endsWith(COUNTER_SUFFIX) ? "counter" : "gauge";
        text.append("# TYPE ").append(PREFIX).append(name).append(' ').append(type).append('\n');
        text.append(PREFIX).append(name).append(' ').append(value).append('\n');
    }

    /**
     * @return Whether the host asked for them.
     */

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * @param enabled Whether to count from now on.
     */

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }
}
