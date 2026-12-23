package com.openrac.common.net.packets.model.servers;

import com.openrac.common.net.packets.model.events.ServerEvent;

import java.util.List;

/**
 * One region heartbeat, with cumulative per-session counters and interval events.
 * @param uptime Seconds since the server started.
 * @param load The machine's load average.
 * @param draining Whether it refuses new rooms.
 * @param sessions Its connected players.
 * @param rooms Its open rooms.
 * @param events What happened since the last report.
 * @param flags Fair-play observations since the last report.
 */

public record ServerReport(long uptime, double load, boolean draining, List<ServerMember> sessions, List<ServerRoom> rooms, List<ServerEvent> events,
                           List<ServerEvent> flags) {
    /**
     * Reads a report from a server without the separate list as one with no observations.
     */

    public ServerReport {
        // V1 peers omit the separate list and ignore it on receipt.
        if (flags == null) flags = List.of();
    }

    /**
     * Creates a heartbeat from a region without fair-play attachments.
     * @param uptime Seconds since the server started.
     * @param load The machine's load average.
     * @param draining Whether it refuses new rooms.
     * @param sessions Its connected players.
     * @param rooms Its open rooms.
     * @param events What happened since the last report.
     */

    public ServerReport(long uptime, double load, boolean draining, List<ServerMember> sessions, List<ServerRoom> rooms, List<ServerEvent> events) {
        this(uptime, load, draining, sessions, rooms, events, List.of());
    }
}
