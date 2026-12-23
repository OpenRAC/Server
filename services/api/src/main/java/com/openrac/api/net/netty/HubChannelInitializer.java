package com.openrac.api.net.netty;

import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelPipeline;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslHandler;

import com.openrac.api.net.netty.handlers.HubReplyHandler;
import com.openrac.common.net.netty.PacketChannelInitializer;
import com.openrac.common.system.constants.TlsConstants;

import java.util.concurrent.TimeUnit;

/**
 * Sets up a connection to the hub: TLS, the packet codecs, then the handler that waits for answers.
 */

public final class HubChannelInitializer extends ChannelInitializer<Channel> {
    private final SslContext tls;
    private final String host;
    private final int port;
    private final HubReplyHandler replies;

    /**
     * @param tls Checks the hub's certificate.
     * @param host The hub's address.
     * @param port The hub's port.
     * @param replies Takes the hub's answers.
     */

    public HubChannelInitializer(SslContext tls, String host, int port, HubReplyHandler replies) {
        this.tls = tls;
        this.host = host;
        this.port = port;
        this.replies = replies;
    }

    /**
     * @param channel A fresh connection.
     */

    @Override
    protected void initChannel(Channel channel) {
        SslHandler secure = tls.newHandler(channel.alloc(), host, port);
        secure.setHandshakeTimeout(TlsConstants.HANDSHAKE_SECONDS, TimeUnit.SECONDS);
        channel.pipeline().addLast(secure, new PacketChannelInitializer() {
            /**
             * @param pipeline The pipeline, after the packet codecs.
             */

            @Override
            protected void addLastHandlers(ChannelPipeline pipeline) {
                pipeline.addLast(replies);
            }
        });
    }
}
