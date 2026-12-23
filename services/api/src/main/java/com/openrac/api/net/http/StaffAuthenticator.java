package com.openrac.api.net.http;

import com.openrac.api.model.auth.StaffPrincipal;

/**
 * Resolves staff sessions for the router.
 */

public interface StaffAuthenticator {
    /**
     * @param context A request to a staff route, with its transaction.
     * @return The operator behind its bearer.
     */

    StaffPrincipal authenticate(ApiContext context);

    /**
     * Refuses operators appointed to some servers only.
     * @param context An authenticated request.
     */

    void requireNetworkWide(ApiContext context);
}
