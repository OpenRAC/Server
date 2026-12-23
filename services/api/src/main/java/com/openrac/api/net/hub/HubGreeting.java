package com.openrac.api.net.hub;

import com.openrac.api.system.constants.HubConstants;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.utils.auth.PlayerKeys;

import java.nio.BufferUnderflowException;

/**
 * What the hub says once it accepts this service. Earlier hubs sent nothing, just the features or just
 * the key.
 * @param networkKey Compares networks of players without storing addresses, empty from an earlier hub.
 * @param features What the hub can do, one bit each in AdminConstants.
 */

public record HubGreeting(String networkKey, int features) {

    /**
     * @param payload The rest of the hub's READY message.
     * @return What it says. A malformed one throws, which closes the link.
     */

    public static HubGreeting read(InputBuffer payload) {
        String networkKey = "";
        // A lone byte is always the features.
        if (payload.size() > 1) {
            networkKey = payload.readStrictString(HubConstants.KEY_LENGTH);
            if (!PlayerKeys.isValid(networkKey) || payload.size() > 1) throw new BufferUnderflowException();
        }
        return new HubGreeting(networkKey, payload.size() == 1 ? payload.readUnsignedByte() : 0);
    }

    /**
     * @param feature One of the bits in AdminConstants.
     * @return Whether the hub can do that.
     */

    public boolean supports(int feature) {
        return (features & feature) != 0;
    }
}
