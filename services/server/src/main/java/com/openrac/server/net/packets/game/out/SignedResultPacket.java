package com.openrac.server.net.packets.game.out;

import com.openrac.common.model.results.SignedResult;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;

/**
 * RESULTS SIGNED_RESULT: a finished match, signed by this server. Players and the hub get the same
 * bytes.
 */

public final class SignedResultPacket extends OutgoingPacket {
    /**
     * @param result The signed match.
     */

    public SignedResultPacket(SignedResult result) {
        super(Packets.RESULTS.ordinal(), Opcodes.Results.SIGNED_RESULT.ordinal());

        writeBytes(result.serialize());
    }
}
