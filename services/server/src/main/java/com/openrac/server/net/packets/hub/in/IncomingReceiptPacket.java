package com.openrac.server.net.packets.hub.in;

import io.netty.channel.ChannelHandlerContext;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.RoutedPacket;
import com.openrac.server.game.match.ResultOutbox;
import com.openrac.server.system.constants.MatchConstants;

/**
 * RESULTS ACK from the hub: it has a signed result, so it needs no other copy.
 */

public final class IncomingReceiptPacket extends RoutedPacket<ChannelHandlerContext> {
    /**
     * Creates the packet; the link is the server's own, so it needs no introduction or limit.
     */

    public IncomingReceiptPacket() {
        super(false);
    }

    /**
     * Reads what became of the copy, and its signature.
     * @param connection The link to the hub.
     * @param payload The packet's payload.
     */

    @Override
    public void handle(ChannelHandlerContext connection, InputBuffer payload) {
        ResultOutbox outbox = ResultOutbox.getCurrent();

        // The hub announces its ranking on the same packet.
        if (payload.size() != 2 + MatchConstants.SIGNATURE_BYTES || payload.readUnsignedByte() != Opcodes.Results.ACK.ordinal() || outbox == null) return;

        outbox.acknowledge(MatchConstants.HUB_ACCOUNT, connection.channel(), payload.readUnsignedByte(), payload.readRemainingBytes());
    }
}
