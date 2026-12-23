package com.openrac.hub;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.util.concurrent.Future;

import com.openrac.hub.admin.Policies;
import com.openrac.hub.admin.AdminController;
import com.openrac.hub.accounts.AccountController;
import com.openrac.hub.accounts.PostgresAccountStore;
import com.openrac.hub.accounts.identity.NameArchive;
import com.openrac.hub.database.Database;
import com.openrac.hub.database.Sql;
import com.openrac.hub.indexer.Ingest;
import com.openrac.hub.indexer.TrustPolicy;
import com.openrac.hub.net.HubChannelInitializer;
import com.openrac.hub.servers.ServerController;
import com.openrac.hub.stats.PostgresStatsStore;
import com.openrac.hub.stats.StatsController;
import com.openrac.identity.ServerKeys;
import com.openrac.net.tls.ServerTls;
import com.openrac.system.Environment;
import com.openrac.utils.Clock;
import com.openrac.utils.logger.Log;

import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * The hub's entry point: the address players reach first. It binds the hub port, opens the
 * account store, and drops game servers that go quiet. A game server process in "all" mode runs
 * one of these beside itself.
 */

public class Hub {
    private final EventLoopGroup bossGroup = new MultiThreadIoEventLoopGroup(1, NioIoHandler.newFactory());
    private final EventLoopGroup workerGroup = new MultiThreadIoEventLoopGroup(NioIoHandler.newFactory());

    private final ServerTls tls;
    private final Path names;
    private String localIssuer = "";

    private Channel channel;
    private Database database; // Null while accounts live in memory.

    // Drops silent servers and expired sessions; never on an event loop's time.
    private final ScheduledExecutorService sweeper = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "hub-sweeper");

        thread.setDaemon(true);

        return thread;
    });

    /** A co-located game service can supply the default pin before the first registration. */
    public void trustLocal(String key) {
        localIssuer = key;
    }

    /**
     * @param tls The hub's TLS and signing keys.
     */

    public Hub(ServerTls tls) {
        this(tls, Path.of(Environment.getString("NAMES_EXPORT", "data/names")));
    }

    /**
     * @param tls The hub's TLS and signing keys.
     * @param names Directory for this hub's public name archive.
     */

    public Hub(ServerTls tls, Path names) {
        this.tls = tls;
        this.names = names;
    }

    /**
     * Loads the environment, then starts the hub on its host and port.
     * @param args The command line arguments, as key value pairs (--hub-port 9000).
     * @throws InterruptedException If binding the port is interrupted.
     */

    public static void main(String[] args) throws InterruptedException {
        // Constants read the environment, so it loads before anything else.
        Environment.load(args);

        Log.setLevel(Log.toLevel(Environment.getString("DEBUG_LEVEL", "all")));
        Log.setDebugging(Environment.getBoolean("DEBUGGING", false));

        Hub hub = new Hub(ServerTls.load("hub"));

        hub.start(Constants.HOST, Constants.PORT);

        Runtime.getRuntime().addShutdownHook(new Thread(hub::stop, "shutdown"));
    }

    /**
     * Opens the account store, binds the address and starts accepting connections.
     * @param host The address to listen on.
     * @param port The hub port.
     * @throws InterruptedException If binding the port is interrupted.
     */

    public void start(String host, int port) throws InterruptedException {
        Log.info("Initializing " + Constants.NAME + " " + Constants.VERSION + "...");

        // Without a database accounts and stats stay in memory, gone on restart.
        if (Constants.DATABASE_URL.isBlank()) Log.notice("No DATABASE_URL: accounts and stats are kept in memory only.");
        else {
            database = new Database(Constants.DATABASE_URL, Constants.DATABASE_USER, Constants.DATABASE_PASSWORD, Constants.DATABASE_POOL_SIZE);

            Sql sql = new Sql(database.getPool());

            AdminController.install(Policies.command(sql));
            AccountController.setStore(new PostgresAccountStore(sql));
            StatsController.setStore(new PostgresStatsStore(sql));
        }

        AccountController.loadKeys(ServerKeys.resolve(tls.getIdentity()));

        String issuers = Environment.getString("RESULT_ISSUERS", "");
        if (issuers.isBlank()) issuers = localIssuer;
        Ingest.install(new Ingest(database == null ? null : new Sql(database.getPool()), new TrustPolicy(issuers),
                AccountController.directory().getLog()::profile));

        channel = new ServerBootstrap()
                .group(bossGroup, workerGroup)
                .channel(NioServerSocketChannel.class)
                .childOption(ChannelOption.TCP_NODELAY, true)
                .childHandler(tls.secure(new HubChannelInitializer(), false))
                .bind(host, port)
                .sync()
                .channel();

        sweeper.scheduleWithFixedDelay(() -> ServerController.sweep(Clock.now()), 1, 1, TimeUnit.SECONDS);
        sweeper.scheduleWithFixedDelay(() -> Background.run("replicate homes", AccountController.directory()::replicate), 5, 30, TimeUnit.SECONDS);
        sweeper.scheduleWithFixedDelay(() -> Background.run("expire website names",
                () -> AccountController.directory().expireReservations(java.time.Instant.now())), 1, 60, TimeUnit.SECONDS);
        sweeper.scheduleWithFixedDelay(AccountController::sweep, Constants.LOGIN_WINDOW_SECONDS, Constants.LOGIN_WINDOW_SECONDS, TimeUnit.SECONDS);
        sweeper.scheduleWithFixedDelay(() -> Background.run("export names", () -> NameArchive.export(names)), 0, 1, TimeUnit.HOURS);

        Log.notice(Constants.NAME + " is listening on " + host + ":" + port + ".");
    }

    /**
     * Closes the listening channel, the event loops and the database.
     */

    public void stop() {
        Log.info("Shutting down " + Constants.NAME + "...");

        // A failed bind leaves no channel to close.
        if (channel != null) channel.close().syncUninterruptibly();

        sweeper.shutdownNow();

        // Both quiet periods run at once before either is awaited.
        Future<?> boss = bossGroup.shutdownGracefully();
        Future<?> workers = workerGroup.shutdownGracefully();

        boss.syncUninterruptibly();
        workers.syncUninterruptibly();

        // Memory accounts need no closing.
        Ingest.install(null);
        if (database != null) database.close();

        Log.notice(Constants.NAME + " stopped.");
    }

    /**
     * @return The credentials for an in-process region's registration link.
     */

    public ServerTls getTls() {
        return tls;
    }
}
