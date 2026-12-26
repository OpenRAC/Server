package com.openrac.api;

import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.nio.NioIoHandler;

import com.openrac.api.controllers.ControllerRegistry;
import com.openrac.api.database.Storage;
import com.openrac.api.model.LiveFeed;
import com.openrac.api.net.http.Router;
import com.openrac.api.net.hub.HubClient;
import com.openrac.api.net.netty.ApiServer;
import com.openrac.api.service.ReportService;
import com.openrac.api.service.ServiceRegistry;
import com.openrac.api.system.constants.BanListConstants;
import com.openrac.api.system.constants.HttpConstants;
import com.openrac.api.system.constants.HubConstants;
import com.openrac.api.system.constants.LiveConstants;
import com.openrac.api.tools.RoleManager;
import com.openrac.api.tools.RoleSocket;
import com.openrac.api.worker.BanListWorker;
import com.openrac.api.worker.NetworkWorker;
import com.openrac.api.worker.SessionWorker;
import com.openrac.common.net.tls.ServerTls;
import com.openrac.common.system.Environment;
import com.openrac.common.utils.logger.Log;

import java.io.IOException;
import java.time.Clock;
import java.util.ServiceLoader;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Starts and stops the administration and website API, on its own or inside the game server.
 */

public final class Engine implements AutoCloseable {
    private final EventLoopGroup group = new MultiThreadIoEventLoopGroup(HttpConstants.EVENT_LOOP_THREADS, NioIoHandler.newFactory());
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2); // A slow hub must not hold up the rest.
    private final Storage storage = new Storage();
    private final HubClient hub;
    private final ApiServer server;
    private final ServiceRegistry services;
    private final Router router;
    private final BanListWorker banLists;
    private final boolean embedded;
    private RoleSocket roleSocket; // Null with PostgreSQL, where the host command connects itself.

    /**
     * @param tls The API's certificate and signing identity.
     * @param localHub The certificate of the hub in this process, or null when it runs elsewhere.
     * @param address Where the hub listens.
     */

    public Engine(ServerTls tls, ServerTls localHub, String address) {
        embedded = localHub != null;
        server = new ApiServer(group, tls);
        hub = new HubClient(group, tls.getIdentity(), ServerTls.hubClient(localHub), address);
        // Without a database the hub's directory is the only one.
        if (storage.isMemory() && !embedded) storage.setRemoteHub(hub);

        services = new ServiceRegistry(storage, tls.getIdentity(), hub, Clock.systemUTC());
        router = ControllerRegistry.createRouter(services);
        banLists = new BanListWorker(storage, services.getNetworkServices().getPolicy());
    }

    /**
     * @param args Overrides of the environment.
     */

    public static void main(String[] args) throws InterruptedException {
        Environment.load(args);
        Log.applySettings();
        Engine api = new Engine(ServerTls.load("api"), null, HubConstants.ADDRESS);
        api.start();
        Runtime.getRuntime().addShutdownHook(new Thread(api::close, "api-shutdown"));
    }

    /**
     * Listens for requests and starts following the hub.
     */

    public void start() throws InterruptedException {
        // A server in this process shares its traffic directly.
        LiveFeed feed = embedded ? ServiceLoader.load(LiveFeed.class).findFirst().orElse(null) : null;
        services.getNetworkServices().getMetrics().setEnabled(LiveConstants.METRICS);
        services.getNetworkServices().getTraffic().start(scheduler, feed, LiveConstants.METRICS);
        server.listen(HttpConstants.BIND, HttpConstants.PORT, router, services.getNetworkServices().getStream());
        if (storage.isMemory()) openRoleSocket();

        scheduler.scheduleWithFixedDelay(() -> banLists.poll(server.getWorkers()), 0, BanListConstants.POLL_SECONDS, TimeUnit.SECONDS);
        scheduler.scheduleWithFixedDelay(new NetworkWorker(services), 0, HubConstants.POLL_SECONDS, TimeUnit.SECONDS);
        scheduler.scheduleWithFixedDelay(new SessionWorker(services), LiveConstants.HEARTBEAT_SECONDS, LiveConstants.HEARTBEAT_SECONDS,
                TimeUnit.SECONDS);
        Log.notice("Admin HTTPS listening on " + HttpConstants.BIND + ":" + server.getPort() + ".");
    }

    /**
     * Releases connections, event streams, the hub link and the database.
     */

    @Override
    public void close() {
        server.stop();
        services.getNetworkServices().getTraffic().stop();
        scheduler.shutdownNow();
        banLists.close();
        server.close();
        hub.close();
        group.shutdownGracefully(0, 2, TimeUnit.SECONDS).syncUninterruptibly();
        try {
            if (roleSocket != null) roleSocket.close();
        } catch (IOException failure) {
            Log.warning("Could not close the local role socket.");
        }
        storage.close();
    }

    /**
     * Shares one report queue between the game server in this process and the website.
     * @param scope The server's registration.
     * @param decision Told about every closed case.
     * @return The queue.
     */

    public ReportService gameReports(String scope, ReportService.Decision decision) {
        if (!embedded) throw new IllegalStateException("A local region is required");

        ReportService reports = new ReportService(storage.getSql(), scope, decision);
        services.getModerationServices().setGameReports(reports);
        return reports;
    }

    /**
     * Opens the way in for the host command. Everything else works without it.
     */

    private void openRoleSocket() {
        try {
            roleSocket = new RoleSocket(new RoleManager(storage, services.getStaffServices().getMembers()));
        } catch (IOException | UnsupportedOperationException unavailable) {
            Log.warning("Local role socket unavailable, so scripts/admin.sh cannot reach this service: " + unavailable + ".");
        }
    }

    /**
     * @return The administrative database, for local fixtures.
     */

    Storage getStorage() {
        return storage;
    }

    /**
     * @return Every service, for local fixtures.
     */

    ServiceRegistry getServices() {
        return services;
    }
}
