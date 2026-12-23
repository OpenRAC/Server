package com.openrac.api.service.network;

import com.openrac.api.model.message.history.EventResponse;
import com.openrac.api.net.http.PageRequest;
import com.openrac.api.system.constants.HistoryConstants;
import com.openrac.api.system.constants.LiveConstants;
import com.openrac.api.utils.TimeUtils;
import com.openrac.common.database.Sql;
import com.openrac.common.database.telemetry.TelemetryEventDao;
import com.openrac.common.database.telemetry.TelemetryEventRow;
import com.openrac.common.net.packets.model.events.ServerEvent;

import java.util.List;

/**
 * Shows what servers reported: joins, refusals, integrity rounds and suspicions. It never shows what
 * anyone wrote or said.
 */

public final class EventService {
    private final NetworkService network;

    /**
     * @param network Knows the servers' names.
     */

    public EventService(NetworkService network) {
        this.network = network;
    }

    /**
     * @param event An event that just arrived and has no number yet.
     * @return It as the open dashboards see it.
     */

    public static EventResponse describe(ServerEvent event) {
        return new EventResponse(event.type().name(), event.room(), event.account(), event.session(), event.reason(), event.channel(), event.count(),
                event.round(), TimeUtils.toIso(event.time()), null, null, null);
    }

    /**
     * @param sql The request's transaction.
     * @param server A server's registration.
     * @param room A room's code there.
     * @param from The first event, in milliseconds since 1970.
     * @param to The last one.
     * @return What happened in the room, the latest first.
     */

    public List<EventResponse> getRoomEvents(Sql sql, int server, String room, long from, long to) {
        return new TelemetryEventDao(sql).findByRoom(server, room, from, to, LiveConstants.ROOM_EVENTS).stream()
                .map(event -> describe(event, null)).toList();
    }

    /**
     * @param sql The request's transaction.
     * @param type The kind of event, empty for all.
     * @param since The oldest one, in milliseconds since 1970.
     * @param page Which part of the list.
     * @return Refusals, failed integrity rounds and suspicions, and one more when there are.
     */

    public List<EventResponse> getIncidents(Sql sql, String type, long since, PageRequest page) {
        return new TelemetryEventDao(sql).findIncidents(type, since, page.getProbe(), page.offset()).stream().map(this::describeWithServer).toList();
    }

    /**
     * @param sql The request's transaction.
     * @param account A player.
     * @return The incidents it took part in, the latest first.
     */

    public List<EventResponse> getIncidents(Sql sql, long account) {
        return new TelemetryEventDao(sql).findIncidents(account, HistoryConstants.PROFILE_ROWS).stream().map(this::describeWithServer).toList();
    }

    /**
     * @param event A stored event.
     * @return It with the name of the server that reported it.
     */

    public EventResponse describeWithServer(TelemetryEventRow event) {
        return describe(event, network.getServerName(event.server()));
    }

    /**
     * @param event A stored event.
     * @param serverName The server's name, or null where the answer names it elsewhere.
     * @return It as staff see it.
     */

    private static EventResponse describe(TelemetryEventRow event, String serverName) {
        return new EventResponse(event.type(), event.room(), event.account(), event.session(), event.reason(), event.channel(), event.count(),
                event.round(), TimeUtils.toIso(event.time()), event.server(), event.id(), serverName);
    }
}
