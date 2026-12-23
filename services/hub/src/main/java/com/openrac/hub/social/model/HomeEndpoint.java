package com.openrac.hub.social.model;

import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.hub.model.Refusal;

/**
 * An address in a signed record, a host and a port.
 */

public final class HomeEndpoint {
    private static final String PATTERN = "([a-zA-Z0-9.-]{1,253}|\\[[a-fA-F0-9:]{2,45}\\]):[1-9][0-9]{0,4}";

    /**
     * Refuses anything that is not a host and a port.
     * @param endpoint The address as signed.
     */

    public static void require(String endpoint) {
        Refusal.HOME.unless(endpoint.matches(PATTERN) && getPort(endpoint) <= NetworkConstants.MAX_PORT);
    }

    /**
     * @param endpoint A valid address.
     * @return Its host.
     */

    public static String getHost(String endpoint) {
        return endpoint.substring(0, endpoint.lastIndexOf(':'));
    }

    /**
     * @param endpoint A valid address.
     * @return Its port.
     */

    public static int getPort(String endpoint) {
        return Integer.parseInt(endpoint.substring(endpoint.lastIndexOf(':') + 1));
    }
}
