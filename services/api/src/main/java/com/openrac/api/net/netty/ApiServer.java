package com.openrac.api.net.netty;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.socket.nio.NioServerSocketChannel;

import com.openrac.api.net.http.Router;
import com.openrac.common.net.tls.ServerTls;

import java.net.InetSocketAddress;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The HTTPS listener. It requires TLS even where game clients may still connect in plain text.
 */

public final class ApiServer implements AutoCloseable {
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final EventLoopGroup group;
    private final ServerTls tls;
    private Channel channel; // Null until it listens.

    /**
     * @param group The event loops, owned by the caller.
     * @param tls The API's certificate and identity.
     */

    public ApiServer(EventLoopGroup group, ServerTls tls) {
        this.group = group;
        this.tls = tls;
    }

    /**
     * Starts listening.
     * @param address Where to listen.
     * @param port The port, zero for any free one.
     * @param router Answers the requests.
     * @param stream Feeds the event streams.
     */

    public void listen(String address, int port, Router router, EventStream stream) throws InterruptedException {
        channel = new ServerBootstrap().group(group).channel(NioServerSocketChannel.class)
                .childHandler(tls.secure(new ApiChannelInitializer(router, stream, workers), true, false)).bind(address, port).sync().channel();
    }

    /**
     * Stops accepting connections.
     */

    public void stop() {
        if (channel != null) channel.close().syncUninterruptibly();
    }

    /**
     * Stops accepting connections and waits for the running requests.
     */

    @Override
    public void close() {
        stop();
        workers.close();
    }

    /**
     * @return The threads requests run on, for other blocking work.
     */

    public ExecutorService getWorkers() {
        return workers;
    }

    /**
     * @return The bound port, which tests let the system choose.
     */

    public int getPort() {
        return ((InetSocketAddress) channel.localAddress()).getPort();
    }
}
