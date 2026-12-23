package com.openrac.server.net.api;

import io.netty.bootstrap.ChannelInitializerExtension;
import io.netty.channel.Channel;

import com.openrac.server.net.netty.handlers.DatagramHandler;

/** Netty finds this class by name and lets it count the game's datagram socket, and no other. */

public final class DatagramFeed extends ChannelInitializerExtension {

    private static volatile DatagramTraffic current; // Null while no game socket is open.

    /**
     * Attaches a counter to the game's datagram socket.
     * @param channel A Bootstrap channel before registration.
     */

    @Override
    public void postInitializeClientChannel(Channel channel) {
        // Exclude registration links and DNS sockets.
        if (channel.pipeline().get(DatagramHandler.class) == null) return;

        DatagramTraffic traffic = new DatagramTraffic();

        channel.pipeline().addFirst(traffic);
        current = traffic;

        channel.closeFuture().addListener(ignored -> {
            // A newer socket keeps its own counter.
            if (current == traffic) current = null;
        });
    }

    /**
     * @return The open game socket's counter, or null without one.
     */

    static DatagramTraffic getCurrent() {
        return current;
    }
}
