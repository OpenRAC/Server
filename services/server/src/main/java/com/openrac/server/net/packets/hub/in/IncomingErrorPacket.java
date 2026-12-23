package com.openrac.server.net.packets.hub.in;

import io.netty.channel.ChannelHandlerContext;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.RoutedPacket;
import com.openrac.server.controllers.HubController;

/**
 * A refusal from the hub.
 */

public class IncomingErrorPacket extends RoutedPacket<ChannelHandlerContext> {
    /**
     * Creates the packet. The link is the server's own, so it needs no introduction or limit.
     */

    public IncomingErrorPacket() {
        super(false);
    }

    /**
     * Tells the link controller why the hub refused.
     * @param context The link to the hub.
     * @param payload The error packet's payload.
     */

    @Override
    public void handle(ChannelHandlerContext context, InputBuffer payload) {
        HubController.refuse(Opcodes.Error.get(payload.readUnsignedByte()));
    }
}
