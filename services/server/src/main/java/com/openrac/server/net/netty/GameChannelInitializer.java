package com.openrac.server.net.netty;

import io.netty.channel.ChannelPipeline;

import com.openrac.common.net.netty.PacketChannelInitializer;
import com.openrac.server.net.netty.handlers.GamePacketHandler;

/**
 * Ends the shared pipeline with the server's packet handler, one per connection.
 */

public class GameChannelInitializer extends PacketChannelInitializer {
    /**
     * Adds the server's packet handler.
     * @param pipeline The channel pipeline being built.
     */

    @Override
    protected void addLastHandlers(ChannelPipeline pipeline) {
        pipeline.addLast("packetHandler", new GamePacketHandler());
    }
}
