package com.openrac.hub.system.constants;

import com.openrac.common.system.Environment;

/**
 * What one connection may send, and how fast.
 */

public class ConnectionConstants {
    public static final int HELLO_TIMEOUT_SECONDS = Environment.getInt("HELLO_TIMEOUT_SECONDS", 10); // Hello or register within this.
    public static final int MAX_CONNECTIONS_PER_ADDRESS = Environment.getInt("MAX_CONNECTIONS_PER_ADDRESS", 8);

    public static final int MAX_NAME_LENGTH = 32;
    public static final int MAX_VERSION_LENGTH = 32;
    public static final int MAX_TOKEN_LENGTH = 64;
    public static final int MAX_FAMILY_FILTER_LENGTH = 32; // The game family a watch of the server list may name.

    // Requests per connection: a burst, then the steady rate per second.
    public static final int REQUEST_BURST = Environment.getInt("HUB_REQUEST_BURST", 10); // Before login: hello, list, login.
    public static final int REQUEST_PER_SECOND = Environment.getInt("HUB_REQUEST_PER_SECOND", 2);
}
