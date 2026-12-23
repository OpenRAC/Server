package com.openrac.api.service.web;

import com.openrac.api.system.constants.WebAuthConstants;

/**
 * Requests an address may make before it has to wait, right or wrong.
 */

public enum WebAllowance {
    NAME_CHECK("check:", WebAuthConstants.MAX_NAME_CHECKS),
    REGISTRATION("register:", WebAuthConstants.MAX_REGISTRATION_ATTEMPTS),
    LAUNCHER_START("launcher:", WebAuthConstants.MAX_LAUNCHER_STARTS),
    LAUNCHER_POLL("poll:", WebAuthConstants.MAX_LAUNCHER_POLLS);

    private final String prefix;
    private final int limit;

    /**
     * @param prefix Keeps the windows of two allowances apart.
     * @param limit The requests per window.
     */

    WebAllowance(String prefix, int limit) {
        this.prefix = prefix;
        this.limit = limit;
    }

    /**
     * @param peer The caller's address, or its IPv6 network.
     * @return The key of its window.
     */

    String getKey(String peer) {
        return prefix + peer;
    }

    /**
     * @return The requests per window.
     */

    int getLimit() {
        return limit;
    }
}
