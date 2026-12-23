package com.openrac.hub.net.netty;

import io.netty.channel.ChannelPipeline;

import com.openrac.common.net.netty.PacketChannelInitializer;
import com.openrac.hub.net.netty.handlers.HubPacketHandler;

/**
 * Ends the shared pipeline with the hub's packet handler, one per connection.
 */

public class HubChannelInitializer extends PacketChannelInitializer {
    /**
     * Adds the hub's packet handler.
     * @param pipeline The channel pipeline being built.
     */

    @Override
    protected void addLastHandlers(ChannelPipeline pipeline) {
        pipeline.addLast("hubHandler", new HubPacketHandler());
    }
}
