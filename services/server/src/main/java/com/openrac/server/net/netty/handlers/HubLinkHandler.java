package com.openrac.server.net.netty.handlers;

import io.netty.channel.ChannelHandlerContext;

import com.openrac.common.net.netty.handlers.PacketHandler;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.RoutedPacket;
import com.openrac.server.controllers.HubController;
import com.openrac.server.net.packets.PacketRouter;

/**
 * Reads what the hub sends this server.
 */

public class HubLinkHandler extends PacketHandler {
    /**
     * Forgets the link when it closes.
     * @param context The channel handler context.
     */

    @Override
    public void channelInactive(ChannelHandlerContext context) {
        HubController.detach(context.channel());

        context.fireChannelInactive();
    }

    /**
     * Routes the hub's answers.
     * @param context The channel handler context.
     * @param packet The packet id.
     * @param payload The rest of the packet.
     */

    @Override
    protected void route(ChannelHandlerContext context, Packets packet, InputBuffer payload) {
        RoutedPacket<ChannelHandlerContext> incoming = PacketRouter.getHub(packet);

        // Nothing else is meant for a server.
        if (incoming != null) incoming.handle(context, payload);
    }
}
