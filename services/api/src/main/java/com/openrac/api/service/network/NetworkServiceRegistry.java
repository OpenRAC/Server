package com.openrac.api.service.network;

import com.openrac.api.database.Storage;
import com.openrac.api.net.hub.HubLink;
import com.openrac.api.net.netty.EventStream;
import com.openrac.api.service.staff.StaffServiceRegistry;

/**
 * Builds the services that show the network as it is now, and act on it.
 */

public final class NetworkServiceRegistry {
    private final NetworkService state = new NetworkService();
    private final EventStream stream;
    private final PolicyService policy;
    private final TrafficService traffic;
    private final MetricsService metrics;
    private final HealthService health;
    private final OverviewService overview;
    private final SessionService sessions;
    private final ServerService servers;
    private final EventService events;
    private final RoomService rooms;
    private final MenuService menus;
    private final ServerCommandService commands;

    /**
     * @param storage The administrative database.
     * @param hub The authenticated link to the hub.
     * @param staff Knows the operators who watch and act.
     */

    public NetworkServiceRegistry(Storage storage, HubLink hub, StaffServiceRegistry staff) {
        stream = new EventStream((authorization, chat) -> staff.getSessions().isActive(storage.getSql(), authorization, chat));
        policy = new PolicyService(storage, hub, state);
        traffic = new TrafficService(stream, state);
        metrics = new MetricsService(state, traffic);
        health = new HealthService(storage, state);
        overview = new OverviewService(state, policy);

        sessions = new SessionService(state, traffic);
        servers = new ServerService(state);
        events = new EventService(state);
        rooms = new RoomService(state, sessions, events);
        menus = new MenuService(state, hub);
        commands = new ServerCommandService(state, hub, staff.getAuthority());
    }

    /**
     * @return The network as the hub last reported it.
     */

    public NetworkService getState() {
        return state;
    }

    /**
     * @return The pages that follow the network live.
     */

    public EventStream getStream() {
        return stream;
    }

    /**
     * @return The service that sends the rules to every server.
     */

    public PolicyService getPolicy() {
        return policy;
    }

    /**
     * @return The service that measures the server in this process.
     */

    public TrafficService getTraffic() {
        return traffic;
    }

    /**
     * @return The service that counts for monitoring.
     */

    public MetricsService getMetrics() {
        return metrics;
    }

    /**
     * @return The service that says whether everything is up.
     */

    public HealthService getHealth() {
        return health;
    }

    /**
     * @return The service that sums the network up.
     */

    public OverviewService getOverview() {
        return overview;
    }

    /**
     * @return The service that lists who is connected.
     */

    public SessionService getSessions() {
        return sessions;
    }

    /**
     * @return The service that lists the game servers.
     */

    public ServerService getServers() {
        return servers;
    }

    /**
     * @return The service that reads what servers reported.
     */

    public EventService getEvents() {
        return events;
    }

    /**
     * @return The service that lists the rooms.
     */

    public RoomService getRooms() {
        return rooms;
    }

    /**
     * @return The service that reads the menus servers add to the game.
     */

    public MenuService getMenus() {
        return menus;
    }

    /**
     * @return The service that sends commands to servers.
     */

    public ServerCommandService getCommands() {
        return commands;
    }
}
