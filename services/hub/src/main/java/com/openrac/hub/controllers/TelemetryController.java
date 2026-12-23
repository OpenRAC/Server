package com.openrac.hub.controllers;

import com.openrac.common.net.packets.model.events.EventEntry;
import com.openrac.common.net.packets.model.events.ServerEvent;
import com.openrac.common.net.packets.model.servers.ServerReport;
import com.openrac.hub.model.GameServer;
import com.openrac.hub.system.constants.TelemetryConstants;
import com.openrac.hub.telemetry.ReportValidator;

import java.util.ArrayDeque;
import java.util.List;

/**
 * Takes the reports of game servers and keeps their latest events for the API to poll.
 */

public final class TelemetryController {
    // Under the class lock. The API resumes after the last sequence.
    private static final ArrayDeque<EventEntry> history = new ArrayDeque<>();
    private static long sequence;

    private TelemetryController() {}

    /**
     * Takes one heartbeat.
     * @param server The reporting registration.
     * @param report Untrusted telemetry from that server.
     */

    public static void accept(GameServer server, ServerReport report) {
        ReportValidator.validate(report);
        server.setReport(new ServerReport(report.uptime(), report.load(), report.draining(), report.sessions(), report.rooms(), List.of()));

        for (ServerEvent event : report.events()) publish(server, event);
        for (ServerEvent flag : report.flags()) publish(server, flag);
    }

    /**
     * @param server The reporting registration.
     * @param event A validated event.
     */

    private static void publish(GameServer server, ServerEvent event) {
        // Unmanaged observations cannot claim a verified match association.
        if (!server.isOfficial() && event.resultId() != null)
            event = new ServerEvent(event.type(), event.room(), event.account(), event.session(), event.reason(), event.channel(),
                    event.count(), event.round(), event.time(), event.match(), event.evidence());

        publish(server.getId(), event);
    }

    /**
     * Adds an event to the history.
     * @param server The source registration, zero for hub events.
     * @param event An event with no personal address or message body.
     */

    public static synchronized void publish(int server, ServerEvent event) {
        history.addLast(new EventEntry(++sequence, server, event));

        // Polling consumers use the sequence to avoid double counting.
        while (history.size() > TelemetryConstants.MAX_HISTORY) history.removeFirst();
    }

    /**
     * @param cursor The last sequence the caller has seen.
     * @return Everything newer, oldest first.
     */

    static synchronized List<EventEntry> getEvents(long cursor) {
        return history.stream().filter(entry -> entry.sequence() > cursor).toList();
    }
}
