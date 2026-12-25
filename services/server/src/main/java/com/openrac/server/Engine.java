package com.openrac.server;

import io.netty.handler.ssl.SslContext;

import com.openrac.common.net.tls.ServerTls;
import com.openrac.common.system.Environment;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.utils.auth.ServerKeys;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.controllers.HubController;
import com.openrac.server.controllers.UiController;
import com.openrac.server.database.ModSetStore;
import com.openrac.server.game.match.ResultOutbox;
import com.openrac.server.game.session.NameReplica;
import com.openrac.server.game.ui.UiHook;
import com.openrac.server.net.discovery.LanAnnouncement;
import com.openrac.server.net.discovery.ServerListing;
import com.openrac.server.net.netty.GameServer;
import com.openrac.server.system.EmbeddedServices;
import com.openrac.server.system.Mode;
import com.openrac.server.system.constants.ConnectionConstants;
import com.openrac.server.system.constants.Constants;
import com.openrac.server.system.constants.DiscoveryConstants;
import com.openrac.server.system.constants.HttpConstants;
import com.openrac.server.system.constants.MapConstants;
import com.openrac.server.system.constants.MatchConstants;
import com.openrac.server.system.constants.RegionConstants;
import com.openrac.server.system.constants.UiConstants;
import com.openrac.server.worker.BanListWorker;
import com.openrac.server.worker.MapWorker;
import com.openrac.server.worker.PartyWorker;
import com.openrac.server.worker.StorageWorker;

import java.nio.file.Path;

/**
 * The entry point. It checks the settings, then starts and stops the server's parts in order. In
 * "all" mode it also runs the hub and the API, on their own ports.
 */

public class Engine {
    private final ServerTls tls = ServerTls.load("server");
    private final GameServer server = new GameServer(tls);
    private final LanAnnouncement lan = new LanAnnouncement();

    private final PartyWorker partyWorker = new PartyWorker();
    private final StorageWorker storageWorker = new StorageWorker();
    private final BanListWorker banListWorker = new BanListWorker();
    private final MapWorker mapWorker = new MapWorker();

    private final ModSetStore modSets = new ModSetStore();
    private final EmbeddedServices services = new EmbeddedServices(); // Idle in every mode but "all".

    private ResultOutbox results;

    /**
     * Loads the environment, then starts the server on its host and port.
     * @param args The command line arguments, as key value pairs (--port 9000).
     * @throws InterruptedException If binding the port is interrupted.
     */

    public static void main(String[] args) throws InterruptedException {
        // Constants read the environment, so it loads before anything else.
        Environment.load(args);

        Log.applySettings();

        // The API alone has a main of its own.
        if (Constants.MODE == Mode.API) {
            EmbeddedServices.runApi(args);
            return;
        }

        // A server the hub or its players could not name never starts.
        if (!checkSettings()) System.exit(1);

        ServerListing.check();
        UiController.load(Path.of(UiConstants.UI_DIRECTORY));
        UiHook.configure(UiConstants.UI_HOOK);

        Engine engine = new Engine();

        engine.start(ConnectionConstants.HOST, ConnectionConstants.PORT);
        engine.startModSets(ConnectionConstants.HOST, HttpConstants.HTTP_PORT);

        Runtime.getRuntime().addShutdownHook(new Thread(engine::stop, "shutdown"));
    }

    /**
     * Checks the region code and the server name before anything binds, logging what is wrong.
     * @return Whether both are usable.
     */

    private static boolean checkSettings() {
        // REGION_NAME is read for one release, then dropped.
        if (!RegionConstants.getOldRegion().isEmpty()) Log.warning("REGION_NAME is deprecated, set REGION to a region code (docs/configuration.md).");

        // Clients can only name the codes they know.
        if (RegionConstants.REGION == null) {
            Log.error("Unknown region code \"" + RegionConstants.REGION_SETTING + "\", not starting. The codes are in docs/configuration.md.");
            return false;
        }

        // The hub refuses a long name, and games draw ASCII only.
        if (!RegionConstants.isServerNameValid()) {
            Log.error("SERVER_NAME must be at most " + NetworkConstants.MAX_SERVER_NAME_LENGTH + " printable ASCII characters, not starting.");
            return false;
        }

        return true;
    }

    /**
     * Starts everything but the HTTP port.
     * @param host The address to listen on.
     * @param port The TCP and UDP port to listen on.
     * @throws InterruptedException If binding the port is interrupted.
     */

    public void start(String host, int port) throws InterruptedException {
        Log.info("Initializing " + Constants.NAME + " " + Constants.VERSION + " (Java " + Runtime.version().feature() + ", log level " + Log.getLevel() + ")...");

        // One process may run the hub its region registers with, started first.
        if (Constants.MODE == Mode.ALL) services.start(host, tls);

        // An official build only follows the official hub.
        if (Constants.OFFICIAL) NameReplica.requireOfficial();

        banListWorker.start();
        mapWorker.start(MapConstants.CUSTOM_MAPS);
        results = ResultOutbox.open(ServerKeys.resolve(tls.getIdentity()), Path.of(MatchConstants.RESULT_FILE), NameReplica.getLog());

        // Only registered modes need hub TLS settings.
        SslContext hubClient = Constants.MODE.registers() ? ServerTls.hubClient(services.getHubTls()) : null;

        server.bindGame(host, port);

        // Players on the same network then find it without a hub.
        if (DiscoveryConstants.LAN_ANNOUNCE) lan.start(server.getAddress());

        storageWorker.start();
        partyWorker.start();

        // Standalone servers have no hub to register with.
        if (Constants.MODE.registers()) HubController.start(server.getWorkerGroup(), HubController.getAddress(Constants.MODE), hubClient);

        Log.notice(Constants.NAME + " is listening on " + host + ":" + port + " (TCP and UDP), as " + Constants.MODE.getName() + ".");
    }

    /**
     * Loads the stored mod sets, binds the HTTP port and saves the sets now and then.
     * @param host The address to listen on.
     * @param port The HTTP port to listen on.
     * @throws InterruptedException If binding the port is interrupted.
     */

    public void startModSets(String host, int port) throws InterruptedException {
        storageWorker.loadModSets(modSets);
        server.bindHttp(host, port, modSets);
        storageWorker.startModSets(modSets);

        Log.notice("Mod sets are on " + host + ":" + port + " (HTTPS), " + modSets.getSize() + " stored.");
    }

    /**
     * Stops everything, in the opposite order.
     */

    public void stop() {
        Log.info("Shutting down " + Constants.NAME + "...");

        // Players stop being sent here before the ports close.
        if (Constants.MODE.registers()) HubController.stop();

        lan.close();
        server.unbind();
        mapWorker.close();
        banListWorker.close();
        partyWorker.close();
        storageWorker.close();
        server.stop();

        // A failed bind stops the server before it opened them.
        if (results != null) results.close();

        services.stop();

        Log.notice(Constants.NAME + " stopped.");
    }

    /**
     * @return The hub and the API of "all" mode, idle in every other.
     */

    public EmbeddedServices getServices() {
        return services;
    }
}
