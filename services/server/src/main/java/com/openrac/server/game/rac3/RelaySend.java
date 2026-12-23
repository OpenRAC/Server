package com.openrac.server.game.rac3;

import com.openrac.common.net.packets.model.relay.RelayKind;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.Rac3Constants;

/**
 * One send as the relay judges it: the raw bytes, who sent it to whom, and what the sender is.
 * @param sender The member who sent it.
 * @param client The sender's client index, -1 without a slot.
 * @param host Whether the sender hosts the party.
 * @param target The session id it is addressed to, or zero for everyone.
 * @param data The raw bytes.
 * @param message The decoded send, or null when it is malformed.
 */

record RelaySend(Session sender, int client, boolean host, int target, byte[] data, Rac3Message message) {
    /**
     * Decodes a send for the party it was made in.
     * @param party The party.
     * @param sender The member who sent it.
     * @param target The session id it is addressed to, or zero for everyone.
     * @param data The raw bytes.
     * @param width How many slots the game has.
     * @return The send.
     */

    static RelaySend read(Party party, Session sender, int target, byte[] data, int width) {
        return new RelaySend(sender, party.getSlot(sender), sender == party.getHost(), target, data, Rac3Message.decode(data, width));
    }

    /**
     * @return Whether it goes to every member.
     */

    boolean isBroadcast() {
        return target == 0;
    }

    /**
     * @return Whether every copy must arrive: plain room packets always do, typed ones say so.
     */

    boolean isReliable() {
        return data[0] == RelayKind.ROOM_PACKET.ordinal() || (data[1] & Rac3Constants.RELIABLE_SEND_FLAG) != 0;
    }
}
