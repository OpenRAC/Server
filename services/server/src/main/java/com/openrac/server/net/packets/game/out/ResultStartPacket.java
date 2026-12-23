package com.openrac.server.net.packets.game.out;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;

import java.util.UUID;

/**
 * RESULTS START: which match runs, and who reports its scores from which report on.
 */

public final class ResultStartPacket extends OutgoingPacket {
    /**
     * @param match The match's id.
     * @param epoch How many times the party's host has changed.
     * @param host The reporting host's session.
     * @param width How many score columns a report has.
     * @param sequence The last report taken from this host.
     */

    public ResultStartPacket(UUID match, int epoch, int host, int width, int sequence) {
        super(Packets.RESULTS.ordinal(), Opcodes.Results.START.ordinal());

        writeLong(match.getMostSignificantBits());
        writeLong(match.getLeastSignificantBits());
        writeInt(epoch);
        writeInt(host);
        writeUnsignedByte(width);
        writeInt(sequence);
    }
}
