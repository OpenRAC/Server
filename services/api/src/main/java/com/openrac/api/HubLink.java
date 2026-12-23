package com.openrac.api;

import com.openrac.net.packets.model.Admin;

/** Boundary between the HTTP service and the authenticated control stream. */

interface HubLink extends AutoCloseable {
    /**
     * @param after Last committed event sequence.
     * @return A coherent view of current registrations and reports.
     */

    Admin.Snapshot snapshot(long after);

    /**
     * @param command Operation to forward.
     * @return Acknowledged status code.
     */

    String execute(Admin.Command command);

    /**
     * @param request Home operation for the primary hub.
     * @return Safe projection or refusal.
     */

    default Admin.SocialReply social(Admin.SocialRequest request) {
        throw Problem.unavailable();
    }

    /**
     * @param request Exact server registration.
     * @return The region's menu publication.
     */

    default Admin.Menus menus(Admin.MenuRequest request) {
        throw Problem.unavailable();
    }

    /** @return The network comparison key from the authenticated hub. */

    default String networkKey() {
        throw Problem.unavailable();
    }

    /** @param request Authenticated player operation. @return Directory result. */

    default Admin.WebReply web(Admin.WebRequest request) {
        throw Problem.unavailable();
    }

    /** Disconnect on API shutdown. */

    @Override
    void close();
}
