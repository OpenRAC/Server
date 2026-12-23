package com.openrac.server.net.packets.hub.out;

import com.openrac.common.net.packets.out.RegisterPacket;
import com.openrac.common.system.constants.AdminConstants;
import com.openrac.server.controllers.RegionController;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.system.constants.ConnectionConstants;
import com.openrac.server.system.constants.Constants;
import com.openrac.server.system.constants.HubConstants;
import com.openrac.server.system.constants.RegionConstants;

/**
 * REGISTER: what this server opens its link to the hub with. It names the region, the optional
 * parts of the link it can handle, and the key of an official server.
 */

public final class RegistrationPacket extends RegisterPacket {
    /**
     * Describes this server as it is now.
     * @param credential The key of an official server, empty for any other.
     */

    public RegistrationPacket(String credential) {
        super(HubConstants.REGION_KEY, RegionConstants.REGION.name(), HubConstants.REGION_HOST, ConnectionConstants.PORT,
                SessionController.getCount(), RegionConstants.SERVER_NAME);

        writeInt(getExtensions());
        writeString(Constants.VERSION);
        writeString(credential);
    }

    /**
     * @return The optional parts of the link this server can handle, one bit each.
     */

    private static int getExtensions() {
        int extensions = AdminConstants.TELEMETRY_V1 | AdminConstants.UI_DESCRIPTIONS | AdminConstants.SERVER_DETAILS | AdminConstants.NAME_SNAPSHOT;

        // Only opted-in regions can receive the hub's private projections.
        if (RegionController.isManaged()) extensions |= AdminConstants.ACTIONS | AdminConstants.GAME_ACTIONS | AdminConstants.TRUST_SCORES;

        return extensions;
    }
}
