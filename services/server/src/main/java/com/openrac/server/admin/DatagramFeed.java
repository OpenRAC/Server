package com.openrac.server.admin;

import io.netty.bootstrap.ChannelInitializerExtension;
import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.channel.socket.DatagramPacket;

import com.openrac.server.net.ServerDatagramHandler;

/** Optional Netty observer. Only the game datagram socket contributes to bandwidth. */

public final class DatagramFeed extends ChannelInitializerExtension {
    static volatile Traffic current;

    /** The socket's event loop owns both counters. Each sampler keeps its own baseline. */
    static final class Traffic extends ChannelDuplexHandler {
        volatile long incoming;
        volatile long outgoing;

        /** Count sealed bytes before the server consumes the datagram. */
        @Override
        public void channelRead(ChannelHandlerContext context, Object message) {
            if (message instanceof DatagramPacket packet) incoming += packet.content().readableBytes();
            context.fireChannelRead(message);
        }

        /** Count the full datagram before forwarding it. */
        @Override
        public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) {
            if (message instanceof DatagramPacket packet) outgoing += packet.content().readableBytes();
            context.write(message, promise);
        }
    }

    /**
     * @param channel A Bootstrap channel before registration.
     */

    @Override
    public void postInitializeClientChannel(Channel channel) {
        // Exclude registration links and DNS sockets.
        if (channel.pipeline().get(ServerDatagramHandler.class) == null) return;

        Traffic traffic = new Traffic();
        channel.pipeline().addFirst(traffic);
        current = traffic;
        channel.closeFuture().addListener(ignored -> {
            if (current == traffic) current = null;
        });
    }
}
