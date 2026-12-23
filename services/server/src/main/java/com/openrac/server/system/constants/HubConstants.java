package com.openrac.server.system.constants;

import com.openrac.common.system.Environment;
import com.openrac.common.system.constants.NetworkConstants;

/**
 * The link to the hub: where a region registers, what it says about itself and how often it reports.
 */

public final class HubConstants {
    public static final String HUB_ADDRESS = Environment.getString("HUB_ADDRESS", "hub.openrac.dev:7177"); // Where a region registers.
    public static final String REGION_KEY = Environment.getString("REGION_KEY", ""); // Sent to the hub, which may ask for one.
    public static final String REGION_HOST = Environment.getString("REGION_HOST", ""); // Empty: the address the hub sees.
    public static final String OFFICIAL_SERVER_KEY = Environment.getString("OFFICIAL_SERVER_KEY", ""); // Empty outside the official regions.
    public static final int REGION_REPORT_SECONDS = Environment.getInt("REGION_REPORT_SECONDS", 5); // The heartbeat to the hub.
    public static final int CLOSING_SECONDS = 2; // How long a stop waits to tell the hub.

    // What waits for the next report to the hub.
    public static final int MAX_EVENTS = 256;
    public static final int MAX_FLAGS = 64;
    public static final int MAX_REFUSALS = 256; // Different ones; repeats are counted.

    // The hub "all" mode runs beside the server, on this machine.
    public static final String LOCAL_HUB_ADDRESS = "127.0.0.1:" + NetworkConstants.HUB_PORT;
}
