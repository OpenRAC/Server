package com.openrac.api;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.timeout.ReadTimeoutHandler;

import com.openrac.net.tls.ServerTls;
import com.openrac.system.Environment;
import com.openrac.utils.logger.Log;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Clock;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** Separate TLS listeners for native administration and the embedded page. */

public final class Api implements AutoCloseable {
    private final EventLoopGroup group = new MultiThreadIoEventLoopGroup(2, NioIoHandler.newFactory());
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final Semaphore capacity = new Semaphore(64);
    private final ScheduledExecutorService poller = Executors.newScheduledThreadPool(2);
    private final ServerTls tls;
    private final HubLink hub;
    private final Storage storage;
    private final Router router;
    private final BanListPoller subscriptions;
    private AutoCloseable cli;
    private Channel channel;
    private Channel page;
    private final boolean embedded;

    /**
     * @param tls Dedicated API certificate and signing identity.
     * @param localHub Local hub for automatic TLS pinning, otherwise null.
     * @param address Registration endpoint.
     */

    public Api(ServerTls tls, ServerTls localHub, String address) {
        this.tls = tls;
        embedded = localHub != null;
        storage = new Storage();
        AdminClient client = new AdminClient(group, tls.getIdentity(), ServerTls.hubClient(localHub), address);
        hub = client;
        if (storage.memory() && localHub == null) storage.remote(client);
        router = new Router(storage, tls.getIdentity(), hub, Clock.systemUTC());
        subscriptions = new BanListPoller(storage, router.live);
    }

    /** Attach the local region to the same case queue as the panel. */
    public GameReports gameReports(String scope, GameReports.Decision decision) {
        if (!embedded) throw new IllegalStateException("A local region is required");
        router.reports = new GameReports(storage.sql, scope, decision);
        return router.reports;
    }

    /** @param args Shared environment overrides. */

    public static void main(String[] args) throws InterruptedException {
        Environment.load(args);
        Api api = new Api(ServerTls.load("api"), null, Environment.getString("HUB_ADDRESS", "hub.openrac.dev:7177"));
        api.start();
        Runtime.getRuntime().addShutdownHook(new Thread(api::close, "api-shutdown"));
    }

    /** Bind HTTPS even when legacy game clients may use plain transport. */

    public void start() throws InterruptedException {
        String bind = Environment.getString("API_BIND", "127.0.0.1");
        int port = Environment.getInt("API_PORT", 7180);
        LiveFeed feed = embedded ? java.util.ServiceLoader.load(LiveFeed.class).findFirst().orElse(null) : null;
        router.live.pulse.configure(poller, feed, Environment.getBoolean("ADMIN_METRICS", false));
        channel = listen(bind, port, false);
        int webPort = Environment.getInt("ADMIN_WEB_PORT", 7771);
        // Unmodified all-mode deployments reserve 7771 for launcher mod codes.
        if (embedded && webPort != 0 && webPort == Environment.getInt("HTTP_PORT", 7771)) {
            webPort = webPort == 7772 ? 7771 : 7772;
            Log.warning("Mod sets already use the admin port. Set HTTP_PORT or ADMIN_WEB_PORT to separate them.");
        }
        String webBind = Environment.getString("ADMIN_WEB_BIND", "127.0.0.1");
        page = listen(webBind, webPort, true);
        String host = webBind.contains(":") ? "[" + webBind + "]" : webBind;
        Log.notice("Open the admin page at https://" + host + ":" + ((InetSocketAddress) page.localAddress()).getPort() + "/admin/");
        if (storage.memory()) {
            try {
                cli = AdminCli.listen(storage);
            } catch (IOException | UnsupportedOperationException unavailable) {
                Log.warning("Local role socket unavailable. Check the API identity directory.");
            }
        }
        poller.scheduleWithFixedDelay(() -> subscriptions.poll(workers), 0, 5, TimeUnit.SECONDS);
        poller.scheduleWithFixedDelay(router.live::poll, 0, 2, TimeUnit.SECONDS);
        poller.scheduleWithFixedDelay(() -> {
            router.live.heartbeat(router);
            try {
                router.sweep();
            } catch (RuntimeException unavailable) {
                Log.warning("Could not expire administrative sessions.");
            }
        }, 15, 15, TimeUnit.SECONDS);
        Log.notice("Admin HTTPS listening on " + bind + ":" + getPort() + ".");
    }

    /** Both listeners require TLS even when legacy players can connect in plain text. */

    private Channel listen(String bind, int port, boolean web) throws InterruptedException {
        return new ServerBootstrap().group(group).channel(NioServerSocketChannel.class).childHandler(tls.secure(new ChannelInitializer<Channel>() {
            /** @param connection A bounded HTTP/1.1 pipeline. */

            @Override
            protected void initChannel(Channel connection) {
                connection.pipeline().addLast(new ReadTimeoutHandler(15), new HttpServerCodec(), new HttpHandler.Bodies(router, workers),
                        new HttpHandler(router, workers, capacity, web));
            }
        }, true, false)).bind(bind, port).sync().channel();
    }

    /** Release HTTP connections, event streams, service links and database leases. */

    @Override
    public void close() {
        if (page != null) page.close().syncUninterruptibly();
        if (channel != null) channel.close().syncUninterruptibly();

        router.live.pulse.stop();
        poller.shutdownNow();
        subscriptions.close();
        workers.close();
        hub.close();
        group.shutdownGracefully(0, 2, TimeUnit.SECONDS).syncUninterruptibly();
        try {
            if (cli != null) cli.close();
        } catch (Exception failure) {
            Log.warning("Could not close the local role socket.");
        }
        storage.close();
    }

    /** @return The actual bound port, including ephemeral test bindings. */

    public int getPort() {
        return ((InetSocketAddress) channel.localAddress()).getPort();
    }
}
