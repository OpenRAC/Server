package com.openrac.server.net.netty;

import io.netty.bootstrap.Bootstrap;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.nio.NioDatagramChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.util.concurrent.Future;

import com.openrac.common.net.tls.ServerTls;
import com.openrac.server.database.ModSetStore;
import com.openrac.server.net.http.HttpChannelInitializer;
import com.openrac.server.net.netty.handlers.DatagramHandler;

import java.net.InetSocketAddress;

/**
 * The server's listening ports: game traffic over TCP and UDP on one port, and the launcher's
 * requests over HTTPS on another. All of them run on the same event loops.
 */

public final class GameServer {
    // One thread accepts connections, the workers run their pipelines.
    private final EventLoopGroup bossGroup = new MultiThreadIoEventLoopGroup(1, NioIoHandler.newFactory());
    private final EventLoopGroup workerGroup = new MultiThreadIoEventLoopGroup(NioIoHandler.newFactory());

    private final ServerTls tls;

    private Channel gameChannel;
    private Channel datagramChannel; // The one socket every session shares.
    private Channel httpChannel; // The launcher's mod sets.

    /**
     * Prepares the event loops without listening yet.
     * @param tls The server's certificate.
     */

    public GameServer(ServerTls tls) {
        this.tls = tls;
    }

    /**
     * Starts taking game connections and datagrams.
     * @param host The address to listen on.
     * @param port The TCP and UDP port to listen on.
     * @throws InterruptedException If binding the port is interrupted.
     */

    public void bindGame(String host, int port) throws InterruptedException {
        gameChannel = bind(host, port, tls.secure(new GameChannelInitializer(), false));

        // Game state may also travel over UDP, on the same port.
        datagramChannel = new Bootstrap()
                .group(workerGroup)
                .channel(NioDatagramChannel.class)
                .handler(new DatagramHandler())
                .bind(host, port)
                .sync()
                .channel();
    }

    /**
     * Starts taking the launcher's requests.
     * @param host The address to listen on.
     * @param port The HTTP port to listen on.
     * @param modSets The sets the launcher stores and reads.
     * @throws InterruptedException If binding the port is interrupted.
     */

    public void bindHttp(String host, int port, ModSetStore modSets) throws InterruptedException {
        httpChannel = bind(host, port, tls.secure(new HttpChannelInitializer(modSets), true));
    }

    /**
     * Binds one TCP port.
     * @param host The address to listen on.
     * @param port The port to listen on.
     * @param initializer Builds each connection's pipeline.
     * @return The listening channel.
     * @throws InterruptedException If binding the port is interrupted.
     */

    private Channel bind(String host, int port, ChannelHandler initializer) throws InterruptedException {
        // Game traffic is small and frequent, so never wait to batch it.
        return new ServerBootstrap()
                .group(bossGroup, workerGroup)
                .channel(NioServerSocketChannel.class)
                .childOption(ChannelOption.TCP_NODELAY, true)
                .childHandler(initializer)
                .bind(host, port)
                .sync()
                .channel();
    }

    /**
     * Stops listening on every port. Open connections live on until {@link #stop()}.
     */

    public void unbind() {
        // A failed bind leaves no channel to close.
        if (gameChannel != null) gameChannel.close().syncUninterruptibly();
        // The same for the datagram port.
        if (datagramChannel != null) datagramChannel.close().syncUninterruptibly();
        // Tests start without the HTTP port.
        if (httpChannel != null) httpChannel.close().syncUninterruptibly();
    }

    /**
     * Shuts the event loops down gracefully, and every connection with them.
     */

    public void stop() {
        // Both quiet periods run at once before either is awaited.
        Future<?> boss = bossGroup.shutdownGracefully();
        Future<?> workers = workerGroup.shutdownGracefully();

        boss.syncUninterruptibly();
        workers.syncUninterruptibly();
    }

    /**
     * @return The event loops connections run on, which the link to the hub shares.
     */

    public EventLoopGroup getWorkerGroup() {
        return workerGroup;
    }

    /**
     * @return Where the server takes game connections.
     */

    public InetSocketAddress getAddress() {
        return (InetSocketAddress) gameChannel.localAddress();
    }
}
