package com.openrac.api.controllers;

import com.openrac.api.net.http.AuditRecord;
import com.openrac.api.net.netty.EventStream;
import com.openrac.api.service.network.PolicyService;

/**
 * What follows a staff change once it is committed. Controllers name the steps in their routes.
 */

public final class ChangeNotifier {
    private final PolicyService policy;
    private final EventStream stream;

    /**
     * @param policy Sends the rules to the servers.
     * @param stream The open dashboards.
     */

    public ChangeNotifier(PolicyService policy, EventStream stream) {
        this.policy = policy;
        this.stream = stream;
    }

    /**
     * Sends the changed rules to every server. A hub that is away gets them later.
     * @param change The committed change.
     */

    void distribute(AuditRecord change) {
        policy.refresh();
    }

    /**
     * Shows the change on every open dashboard.
     * @param change The committed change.
     */

    void announce(AuditRecord change) {
        stream.announce(change);
    }

    /**
     * Closes the dashboards of operators the change signed out.
     * @param change The committed change.
     */

    void recheckSessions(AuditRecord change) {
        stream.sendHeartbeats();
    }
}
