package com.openrac.api.service.network;

import com.openrac.api.database.Storage;
import com.openrac.api.net.hub.HubLink;
import com.openrac.common.database.staff.StaffDao;
import com.openrac.common.moderation.Policies;
import com.openrac.common.net.packets.model.admin.AdminCommand;
import com.openrac.common.net.packets.model.policy.RoleGrant;

/**
 * Sends the network's rules to the hub: bans, mutes, roles and settings, always all of them at once.
 * A decision is already stored when this runs, so a failure only delays it until the next poll.
 */

public final class PolicyService {
    private static final String ACCEPTED = "OK";

    private final Storage storage;
    private final HubLink hub;
    private final NetworkService network;
    private volatile boolean pending = true;
    private long nextExpiry = Long.MAX_VALUE;

    /**
     * @param storage Where the rules are kept.
     * @param hub Passes them to every server.
     * @param network Learns when the hub is unreachable.
     */

    public PolicyService(Storage storage, HubLink hub, NetworkService network) {
        this.storage = storage;
        this.hub = hub;
        this.network = network;
    }

    /**
     * Has the next poll send the rules again. Several changes then share one message.
     */

    public synchronized void requestRefresh() {
        pending = true;
    }

    /**
     * Sends the rules when something changed, or when an appointment ended by itself.
     * @param now The current time in milliseconds.
     */

    public synchronized void refreshIfNeeded(long now) {
        if (pending || now >= nextExpiry) refresh();
    }

    /**
     * Sends the rules now.
     */

    public synchronized void refresh() {
        pending = true;
        try {
            AdminCommand command = storage.getSql().compute(sql -> {
                // Exceptions, keys and local decisions must belong together.
                new StaffDao(sql).lock();
                return Policies.createCommand(sql, storage.isMemory());
            });
            nextExpiry = command.policy().grants().stream().mapToLong(RoleGrant::expires).filter(end -> end > 0).min().orElse(Long.MAX_VALUE);
            pending = !ACCEPTED.equals(hub.execute(command));
        } catch (RuntimeException unavailable) {
            network.disconnect();
        }
    }

    /**
     * @return Whether the hub still works with older rules.
     */

    boolean isPending() {
        return pending;
    }
}
