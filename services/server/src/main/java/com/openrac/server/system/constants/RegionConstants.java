package com.openrac.server.system.constants;

import com.openrac.common.net.packets.model.servers.Regions;
import com.openrac.common.system.Environment;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.utils.Utils;

/**
 * How this server is named in the lists: its region code and its own name.
 */

public final class RegionConstants {
    public static final String REGION_SETTING = readRegion(); // The code asked for, which may be unknown.
    public static final Regions REGION = Regions.get(REGION_SETTING); // Null for an unknown code, which stops the server.
    public static final String SERVER_NAME = Environment.getString("SERVER_NAME", "").strip(); // Empty: clients show the region alone.

    /**
     * Reads the region code from REGION. REGION_NAME, from before codes, stands in for one release
     * while REGION is left at LOCAL.
     * @return The code asked for, not yet checked against the list.
     */

    private static String readRegion() {
        String region = Environment.getString("REGION", Regions.LOCAL.name());
        String old = getOldRegion();

        // Without REGION_NAME, or with REGION set, REGION decides.
        if (old.isEmpty() || Regions.get(region) != Regions.LOCAL) return region;

        return old;
    }

    /**
     * @return REGION_NAME as an older .env sets it, empty when unset.
     */

    public static String getOldRegion() {
        return Environment.getString("REGION_NAME", "").strip();
    }

    /**
     * @return Whether SERVER_NAME fits the lists: printable ASCII within the length cap.
     */

    public static boolean isServerNameValid() {
        return Utils.isPrintable(SERVER_NAME, NetworkConstants.MAX_SERVER_NAME_LENGTH);
    }
}
