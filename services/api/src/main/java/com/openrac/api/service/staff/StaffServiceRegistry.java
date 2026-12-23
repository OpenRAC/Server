package com.openrac.api.service.staff;

import com.openrac.api.database.Storage;
import com.openrac.common.utils.auth.ServerKey;

import java.time.Clock;

/**
 * Builds the services that know the operators: who they are, how they sign in and what they may do.
 */

public final class StaffServiceRegistry {
    private final AuthorityService authority = new AuthorityService();
    private final AttemptLimiter attempts;
    private final StaffSessionService sessions;
    private final StaffSignInService signIns;
    private final StaffService members;
    private final ServerRoleService serverRoles;
    private final AuditService audit = new AuditService();
    private final SettingsService settings = new SettingsService();

    /**
     * @param storage The administrative database.
     * @param identity The API's own key.
     * @param clock Tells the time to everything that expires.
     */

    public StaffServiceRegistry(Storage storage, ServerKey identity, Clock clock) {
        attempts = new AttemptLimiter(clock);
        sessions = new StaffSessionService(authority, clock);
        signIns = new StaffSignInService(identity, attempts, sessions, clock);
        members = new StaffService(storage, authority);
        serverRoles = new ServerRoleService(storage, authority);
    }

    /**
     * @return The service that knows who may act on whom.
     */

    public AuthorityService getAuthority() {
        return authority;
    }

    /**
     * @return The limits on failed sign-ins.
     */

    public AttemptLimiter getAttempts() {
        return attempts;
    }

    /**
     * @return The service that opens and ends staff sessions.
     */

    public StaffSessionService getSessions() {
        return sessions;
    }

    /**
     * @return The service that checks passwords and second factors.
     */

    public StaffSignInService getSignIns() {
        return signIns;
    }

    /**
     * @return The service that gives and takes staff roles.
     */

    public StaffService getMembers() {
        return members;
    }

    /**
     * @return The service that gives and takes roles on one game server.
     */

    public ServerRoleService getServerRoles() {
        return serverRoles;
    }

    /**
     * @return The service that reads what staff did.
     */

    public AuditService getAudit() {
        return audit;
    }

    /**
     * @return The service that reads and changes the switches of every server.
     */

    public SettingsService getSettings() {
        return settings;
    }
}
