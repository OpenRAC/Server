package com.openrac.server.net.hub;

import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslHandler;

import com.openrac.common.system.constants.TlsConstants;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.controllers.HubController;
import com.openrac.server.net.netty.HubLinkInitializer;

import java.util.concurrent.TimeUnit;

/**
 * Opens connections to the hub, one attempt at a time, and hands over each one that authenticated.
 */

public final class HubConnector {
    private final EventLoopGroup group;
    private final SslContext tls;
    private final String host;
    private final int port;

    private volatile boolean warned; // Whether this outage was logged already.
    private volatile boolean connecting; // An attempt is under way, so the next one waits.

    /**
     * @param group The event loops the link runs on.
     * @param address The hub's host:port.
     * @param tls The authenticated TLS configuration for this hub.
     */

    public HubConnector(EventLoopGroup group, String address, SslContext tls) {
        int colon = address.lastIndexOf(':');

        this.group = group;
        this.tls = tls;

        // IPv6 addresses come in brackets.
        host = address.substring(0, colon).replace("[", "").replace("]", "");
        port = Integer.parseInt(address.substring(colon + 1));
    }

    /**
     * Connects to the hub, and registers once connected.
     */

    public void connect() {
        // Heartbeats that pile up behind a stall would each open a link.
        if (connecting) return;

        connecting = true;

        new Bootstrap()
                .group(group)
                .channel(NioSocketChannel.class)
                .option(ChannelOption.TCP_NODELAY, true)
                .handler(new ChannelInitializer<Channel>() {
                    /**
                     * Puts TLS ahead of the link's own pipeline.
                     * @param link The outbound connection, before TCP connects.
                     */

                    @Override
                    protected void initChannel(Channel link) {
                        SslHandler handler = tls.newHandler(link.alloc(), host, port);

                        handler.setHandshakeTimeout(TlsConstants.HANDSHAKE_SECONDS, TimeUnit.SECONDS);
                        link.pipeline().addLast(handler, new HubLinkInitializer());
                    }
                })
                .connect(host, port)
                .addListener((ChannelFutureListener) this::handleConnected);
    }

    /**
     * Waits for the TLS handshake, or leaves it to the next attempt.
     * @param attempt The finished TCP connection attempt.
     */

    private void handleConnected(ChannelFuture attempt) {
        // The hub is not up: the next heartbeat tries again.
        if (!attempt.isSuccess()) {
            // One line per outage, not one per attempt.
            if (!warned) Log.warning("Could not reach the hub at " + host + ":" + port + ", retrying.");

            warned = true;
            connecting = false;
            return;
        }

        Channel link = attempt.channel();

        link.pipeline().get(SslHandler.class).handshakeFuture().addListener(handshake -> {
            // Registration carries a secret and must wait for authentication.
            if (handshake.isSuccess()) {
                warned = false;
                HubController.attach(link);
            } else {
                Log.warning("TLS to hub " + host + ":" + port + " failed: " + handshake.cause().getMessage() + ".");
                link.close();
            }

            connecting = false;
        });
    }
}
