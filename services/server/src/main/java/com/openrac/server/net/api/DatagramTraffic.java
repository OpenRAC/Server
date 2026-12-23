package com.openrac.server.net.api;

import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.channel.socket.DatagramPacket;

/**
 * Counts the sealed bytes of the game's datagram socket. The socket's event loop owns both
 * counters, so each sampler keeps its own baseline.
 */

final class DatagramTraffic extends ChannelDuplexHandler {

    private volatile long incoming;
    private volatile long outgoing;

    /**
     * Counts sealed bytes before the server consumes the datagram.
     * @param context The socket's context.
     * @param message The datagram.
     */

    @Override
    public void channelRead(ChannelHandlerContext context, Object message) {
        // Other messages carry no traffic.
        if (message instanceof DatagramPacket packet) incoming += packet.content().readableBytes();

        context.fireChannelRead(message);
    }

    /**
     * Counts the full datagram before it is written.
     * @param context The socket's context.
     * @param message The datagram.
     * @param promise Completes with the write.
     */

    @Override
    public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) {
        // Other messages carry no traffic.
        if (message instanceof DatagramPacket packet) outgoing += packet.content().readableBytes();

        context.write(message, promise);
    }

    /**
     * @return The bytes received since the socket opened.
     */

    long getIncoming() {
        return incoming;
    }

    /**
     * @return The bytes sent since the socket opened.
     */

    long getOutgoing() {
        return outgoing;
    }
}
