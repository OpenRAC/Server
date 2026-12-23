package com.openrac.api.service;

import com.openrac.api.database.Storage;
import com.openrac.api.net.hub.HubLink;
import com.openrac.api.service.history.HistoryServiceRegistry;
import com.openrac.api.service.moderation.ModerationServiceRegistry;
import com.openrac.api.service.network.NetworkServiceRegistry;
import com.openrac.api.service.staff.StaffServiceRegistry;
import com.openrac.api.service.web.WebServiceRegistry;
import com.openrac.common.utils.auth.ServerKey;

import java.time.Clock;

/**
 * Builds every service once and hands them out, grouped by what they are about.
 */

public final class ServiceRegistry {
    private final Storage storage;
    private final HubLink hub;
    private final StaffServiceRegistry staffServices;
    private final NetworkServiceRegistry networkServices;
    private final ModerationServiceRegistry moderationServices;
    private final HistoryServiceRegistry historyServices;
    private final WebServiceRegistry website;

    /**
     * @param storage The administrative database.
     * @param identity The API's own key.
     * @param hub The authenticated link to the hub.
     * @param clock Tells the time to everything that expires.
     */

    public ServiceRegistry(Storage storage, ServerKey identity, HubLink hub, Clock clock) {
        this.storage = storage;
        this.hub = hub;
        staffServices = new StaffServiceRegistry(storage, identity, clock);
        networkServices = new NetworkServiceRegistry(storage, hub, staffServices);
        moderationServices = new ModerationServiceRegistry(storage, hub, staffServices);
        historyServices = new HistoryServiceRegistry(storage, hub, networkServices);
        website = new WebServiceRegistry(storage, hub, networkServices.getState(), clock);
    }

    /**
     * @return The administrative database.
     */

    public Storage getStorage() {
        return storage;
    }

    /**
     * @return The authenticated link to the hub.
     */

    public HubLink getHub() {
        return hub;
    }

    /**
     * @return The services that know the operators.
     */

    public StaffServiceRegistry getStaffServices() {
        return staffServices;
    }

    /**
     * @return The services that show and command the network.
     */

    public NetworkServiceRegistry getNetworkServices() {
        return networkServices;
    }

    /**
     * @return The services that decide about players.
     */

    public ModerationServiceRegistry getModerationServices() {
        return moderationServices;
    }

    /**
     * @return The services that keep the past.
     */

    public HistoryServiceRegistry getHistoryServices() {
        return historyServices;
    }

    /**
     * @return The services players use themselves.
     */

    public WebServiceRegistry getWebsite() {
        return website;
    }
}
