package com.openrac.server.system.constants;

import com.openrac.common.system.Environment;
import com.openrac.server.system.Mode;

/**
 * What the whole process is: its name, version and mode, and how much it logs. Every domain keeps
 * its own limits and settings in a class beside this one, such as {@link PartyConstants} or
 * {@link RelayConstants}. Settings come from the environment (.env.defaults at the repository
 * root, overridden by a local .env), read once it is loaded.
 */

public class Constants {
    public static final String NAME = Environment.getString("NAME", "OpenRAC Server");
    public static final String VERSION = "1.0.0";

    public static final Mode MODE = Mode.get(Environment.getString("MODE", Mode.REGION.getName())); // A region, or a region and its hub.
    public static final boolean OFFICIAL = MODE == Mode.REGION && !HubConstants.OFFICIAL_SERVER_KEY.isBlank()
            || MODE == Mode.ALL && Environment.getBoolean("OFFICIAL_HUB", false);

    public static final String DEBUG_LEVEL = Environment.getString("DEBUG_LEVEL", "all");
    public static final boolean DEBUGGING = Environment.getBoolean("DEBUGGING", false);
}
