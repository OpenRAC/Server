package com.openrac.hub.net;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.util.concurrent.Future;

import com.openrac.common.net.tls.ServerTls;
import com.openrac.hub.net.netty.HubChannelInitializer;

/**
 * The hub's listener: it binds the hub port and runs the event loops of every connection.
 */

public final class HubServer {
    private final EventLoopGroup bossGroup = new MultiThreadIoEventLoopGroup(1, NioIoHandler.newFactory());
    private final EventLoopGroup workerGroup = new MultiThreadIoEventLoopGroup(NioIoHandler.newFactory());

    private final ServerTls tls;
    private Channel channel;

    /**
     * @param tls The hub's TLS and signing keys.
     */

    public HubServer(ServerTls tls) {
        this.tls = tls;
    }

    /**
     * Binds the address and starts accepting connections.
     * @param host The address to listen on.
     * @param port The hub port.
     * @throws InterruptedException If binding the port is interrupted.
     */

    public void start(String host, int port) throws InterruptedException {
        channel = new ServerBootstrap()
                .group(bossGroup, workerGroup)
                .channel(NioServerSocketChannel.class)
                .childOption(ChannelOption.TCP_NODELAY, true)
                .childHandler(tls.secure(new HubChannelInitializer(), false))
                .bind(host, port)
                .sync()
                .channel();
    }

    /**
     * Stops accepting connections.
     */

    public void closeListener() {
        // A failed bind leaves no channel to close.
        if (channel != null) channel.close().syncUninterruptibly();
    }

    /**
     * Ends the event loops, and every connection with them.
     */

    public void stop() {
        // Both quiet periods run at once before either is awaited.
        Future<?> boss = bossGroup.shutdownGracefully();
        Future<?> workers = workerGroup.shutdownGracefully();

        boss.syncUninterruptibly();
        workers.syncUninterruptibly();
    }
}
