package com.openrac.server.net.netty;

import io.netty.channel.ChannelPipeline;

import com.openrac.common.net.netty.PacketChannelInitializer;
import com.openrac.server.net.netty.handlers.HubLinkHandler;

/**
 * Ends the shared pipeline with the handler for what the hub sends this server.
 */

public class HubLinkInitializer extends PacketChannelInitializer {
    /**
     * Adds the link's packet handler.
     * @param pipeline The channel pipeline being built.
     */

    @Override
    protected void addLastHandlers(ChannelPipeline pipeline) {
        pipeline.addLast("hubHandler", new HubLinkHandler());
    }
}
