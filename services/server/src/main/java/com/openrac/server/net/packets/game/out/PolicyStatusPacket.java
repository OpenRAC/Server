package com.openrac.server.net.packets.game.out;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.server.net.discovery.OperatorPolicy;
import com.openrac.server.system.constants.DiscoveryConstants;
import com.openrac.server.system.constants.RegionConstants;

/**
 * STATUS, first version: the operator's rules and recommendations. It names no player and no
 * client address.
 */

public final class PolicyStatusPacket extends OutgoingPacket {
    /**
     * @param policy What the operator asks of players.
     * @param players The players online.
     */

    public PolicyStatusPacket(OperatorPolicy policy, int players) {
        super(Packets.STATUS.ordinal(), DiscoveryConstants.STATUS_VERSION);

        // Bit 0 flags hidden and bit 1 flags locked.
        writeUnsignedByte((policy.hidden() ? 1 : 0) | (policy.locked() ? 2 : 0));
        writeInt(players);
        writeString(RegionConstants.SERVER_NAME);
        writeString(RegionConstants.REGION.name());
        writeString(policy.rules());
        writeString(policy.privacy());

        writeUnsignedByte(policy.recommendations().size());
        policy.recommendations().forEach(this::writeString);
    }
}
