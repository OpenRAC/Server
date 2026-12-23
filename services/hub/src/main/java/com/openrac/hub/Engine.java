package com.openrac.hub;

import com.openrac.common.database.Database;
import com.openrac.common.database.Sql;
import com.openrac.common.database.results.MemoryResultIndexDao;
import com.openrac.common.database.results.PostgresResultIndexDao;
import com.openrac.common.database.results.ResultIndexDao;
import com.openrac.common.database.stats.PostgresStatsDao;
import com.openrac.common.moderation.Policies;
import com.openrac.common.net.tls.ServerTls;
import com.openrac.common.system.Environment;
import com.openrac.common.system.constants.DatabaseConstants;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.utils.auth.ServerKeys;
import com.openrac.common.utils.logger.Log;
import com.openrac.hub.controllers.AccountController;
import com.openrac.hub.controllers.DirectoryController;
import com.openrac.hub.controllers.PolicyController;
import com.openrac.hub.controllers.RankingController;
import com.openrac.hub.controllers.StatsController;
import com.openrac.hub.database.PostgresHubStorage;
import com.openrac.hub.net.HubServer;
import com.openrac.hub.ranking.ResultIndex;
import com.openrac.hub.ranking.TrustPolicy;
import com.openrac.hub.system.constants.DirectoryConstants;
import com.openrac.hub.system.constants.HubConstants;
import com.openrac.hub.system.constants.RankingConstants;
import com.openrac.hub.worker.UpkeepWorker;

import java.nio.file.Path;

/**
 * The hub's entry point: the address players reach first. It opens the storage, loads the name
 * directory and the ranking, and starts the listener and the upkeep. A game server process in "all"
 * mode runs one of these beside itself.
 */

public class Engine {
    private final ServerTls tls;
    private final HubServer server;
    private final UpkeepWorker upkeep;

    private String localIssuer = ""; // The co-located game server's key.
    private Database database; // Null while accounts live in memory.

    /**
     * Creates a hub that keeps its public name archive where the environment says.
     * @param tls The hub's TLS and signing keys.
     */

    public Engine(ServerTls tls) {
        this(tls, Path.of(DirectoryConstants.getExportFolder()));
    }

    /**
     * @param tls The hub's TLS and signing keys.
     * @param names Directory for this hub's public name archive.
     */

    public Engine(ServerTls tls, Path names) {
        this.tls = tls;
        this.server = new HubServer(tls);
        this.upkeep = new UpkeepWorker(names);
    }

    /**
     * Loads the environment, then starts the hub on its host and port.
     * @param args The command line arguments, as key value pairs (--hub-port 9000).
     * @throws InterruptedException If binding the port is interrupted.
     */

    public static void main(String[] args) throws InterruptedException {
        // Constants read the environment, so it loads before anything else.
        Environment.load(args);

        Log.setLevel(Log.toLevel(HubConstants.DEBUG_LEVEL));
        Log.setDebugging(HubConstants.DEBUGGING);

        Engine hub = new Engine(ServerTls.load("hub"));

        hub.start(HubConstants.HOST, NetworkConstants.HUB_PORT);

        Runtime.getRuntime().addShutdownHook(new Thread(hub::stop, "shutdown"));
    }

    /**
     * Pins a co-located game server's key before the first registration, for a hub without pins of its
     * own.
     * @param key The key that signs its results.
     */

    public void trustLocal(String key) {
        localIssuer = key;
    }

    /**
     * Loads everything, binds the address and starts accepting connections.
     * @param host The address to listen on.
     * @param port The hub port.
     * @throws InterruptedException If binding the port is interrupted.
     */

    public void start(String host, int port) throws InterruptedException {
        Log.info("Initializing " + HubConstants.NAME + " " + HubConstants.VERSION + "...");

        ResultIndexDao results = openStorage();

        DirectoryController.load(ServerKeys.resolve(tls.getIdentity()));
        RankingController.install(new ResultIndex(results, createTrust(), DirectoryController.getDirectory().getLog()::getProfile));

        server.start(host, port);
        upkeep.start();

        Log.notice(HubConstants.NAME + " is listening on " + host + ":" + port + ".");
    }

    /**
     * Opens the configured database, or leaves the accounts and stats in memory.
     * @return Where the signed results are kept.
     */

    private ResultIndexDao openStorage() {
        // Without a database accounts and stats are gone on restart.
        if (DatabaseConstants.URL.isBlank()) {
            Log.notice("No DATABASE_URL: accounts and stats are kept in memory only.");
            return new MemoryResultIndexDao();
        }

        database = new Database(DatabaseConstants.URL, DatabaseConstants.USER, DatabaseConstants.PASSWORD, DatabaseConstants.POOL_SIZE);

        Sql sql = new Sql(database.getPool());

        PolicyController.install(Policies.createCommand(sql));
        AccountController.setStorage(new PostgresHubStorage(sql));
        StatsController.setStats(new PostgresStatsDao(sql));

        return new PostgresResultIndexDao(sql);
    }

    /**
     * @return The operator's pinned issuers, or the local game server alone.
     */

    private TrustPolicy createTrust() {
        String issuers = RankingConstants.getIssuers();

        return new TrustPolicy(issuers.isBlank() ? localIssuer : issuers);
    }

    /**
     * Closes the listening channel, the event loops and the database.
     */

    public void stop() {
        Log.info("Shutting down " + HubConstants.NAME + "...");

        server.closeListener();
        upkeep.stop();
        server.stop();

        RankingController.install(null);

        // Memory accounts need no closing.
        if (database != null) database.close();

        Log.notice(HubConstants.NAME + " stopped.");
    }

    /**
     * @return The credentials for an in-process region's registration link.
     */

    public ServerTls getTls() {
        return tls;
    }
}
