package com.openrac.api.net.http;

import com.openrac.api.model.auth.StaffPrincipal;
import com.openrac.api.service.staff.AttemptLimiter;
import com.openrac.api.service.staff.AuthorityService;
import com.openrac.api.service.staff.StaffSessionService;
import com.openrac.api.system.constants.HttpConstants;
import com.openrac.api.utils.auth.BearerTokens;

/**
 * Resolves operators from their bearer token. Website sessions are never accepted here.
 */

public final class StaffSessionAuthenticator implements StaffAuthenticator {
    private static final String NETWORK_WIDE = ""; // The scope only an unrestricted appointment covers.

    private final StaffSessionService sessions;
    private final AuthorityService authority;
    private final AttemptLimiter limiter;

    /**
     * @param sessions Knows the live sessions.
     * @param authority Knows which servers an operator covers.
     * @param limiter Counts session checks on the sign-in paths.
     */

    public StaffSessionAuthenticator(StaffSessionService sessions, AuthorityService authority, AttemptLimiter limiter) {
        this.sessions = sessions;
        this.authority = authority;
        this.limiter = limiter;
    }

    /**
     * @param context A request to a staff route, with its transaction or the pool.
     * @return The operator behind its bearer.
     */

    @Override
    public StaffPrincipal authenticate(ApiContext context) {
        ApiRequest request = context.getRequest();
        boolean signInPath = request.getPath().startsWith(HttpConstants.AUTH_PREFIX);
        // Only these paths answer to guessed tokens cheaply.
        if (signInPath) limiter.countSessionCheck(request.getNetwork());

        StaffPrincipal operator = sessions.find(context.getSql(), BearerTokens.read(request.getAuthorization()));
        context.getAudit().setActor(operator.id());
        if (signInPath) limiter.countSessionCheck(operator.id());
        // An open event stream does not count as use.
        if (!context.getRoute().isPassive()) sessions.touch(context.getSql(), operator);

        return operator;
    }

    /**
     * Refuses operators appointed to some servers only.
     * @param context An authenticated request.
     */

    @Override
    public void requireNetworkWide(ApiContext context) {
        authority.getAppointment(context.getSql(), context.getStaff().id()).require(NETWORK_WIDE);
    }
}
