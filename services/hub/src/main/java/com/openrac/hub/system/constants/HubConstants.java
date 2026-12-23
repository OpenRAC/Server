package com.openrac.hub.system.constants;

import com.openrac.common.system.Environment;

/**
 * What the hub is called and where it listens, read from the environment once it is loaded
 * (.env.defaults at the repository root, overridden by a local .env).
 */

public class HubConstants {
    public static final String NAME = Environment.getString("HUB_NAME", "OpenRAC Hub");
    public static final String VERSION = "1.0.0";
    public static final String HOST = Environment.getString("HOST", "0.0.0.0");

    public static final String DEBUG_LEVEL = Environment.getString("DEBUG_LEVEL", "all");
    public static final boolean DEBUGGING = Environment.getBoolean("DEBUGGING", false);
}
