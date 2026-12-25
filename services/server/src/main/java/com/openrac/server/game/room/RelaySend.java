package com.openrac.server.game.room;

import com.openrac.common.net.packets.model.relay.RelayKind;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.MessageConstants;

/**
 * One send as the relay judges it: the raw bytes, who sent it to whom, and what the sender is.
 * @param sender The member who sent it.
 * @param client The sender's client index, -1 without a slot.
 * @param host Whether the sender hosts the party.
 * @param target The session id it is addressed to, or zero for everyone.
 * @param data The raw bytes.
 * @param message The decoded send, or null when it is malformed.
 */

public record RelaySend(Session sender, int client, boolean host, int target, byte[] data, GameMessage message) {
    /**
     * @return Whether it goes to every member.
     */

    public boolean isBroadcast() {
        return target == 0;
    }

    /**
     * @return Whether every copy must arrive: plain room packets always do, typed ones say so.
     */

    public boolean isReliable() {
        return data[0] == RelayKind.ROOM_PACKET.ordinal() || (data[1] & MessageConstants.RELIABLE_SEND_FLAG) != 0;
    }
}
