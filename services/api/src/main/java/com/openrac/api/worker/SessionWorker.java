package com.openrac.api.worker;

import com.openrac.api.database.Storage;
import com.openrac.api.net.netty.EventStream;
import com.openrac.api.service.ServiceRegistry;
import com.openrac.api.service.staff.StaffSessionService;
import com.openrac.api.service.web.WebSessionService;
import com.openrac.common.utils.logger.Log;

/**
 * Ends event streams whose session is over, and deletes old sessions.
 */

public final class SessionWorker implements Runnable {
    private final Storage storage;
    private final EventStream stream;
    private final StaffSessionService staff;
    private final WebSessionService players;

    /**
     * @param services Knows both kinds of session.
     */

    public SessionWorker(ServiceRegistry services) {
        storage = services.getStorage();
        stream = services.getNetworkServices().getStream();
        staff = services.getStaffServices().getSessions();
        players = services.getWebsite().getSessions();
    }

    /**
     * Runs once. A failure must not end the schedule.
     */

    @Override
    public void run() {
        stream.sendHeartbeats();
        try {
            staff.deleteExpired(storage.getSql());
            players.sweep(storage.getSql());
        } catch (RuntimeException unavailable) {
            Log.warning("Could not expire administrative sessions.");
        }
    }
}
