package com.openrac.api.database;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.hub.HubClient;
import com.openrac.common.database.Database;
import com.openrac.common.database.Sql;
import com.openrac.common.database.history.GameHistoryDao;
import com.openrac.common.database.history.MemoryGameHistoryDao;
import com.openrac.common.database.history.PostgresGameHistoryDao;
import com.openrac.common.database.memory.HubMemory;
import com.openrac.common.database.players.PlayerDao;
import com.openrac.common.database.results.PostgresResultDao;
import com.openrac.common.database.results.ResultDao;
import com.openrac.common.database.stats.MemoryStatsDao;
import com.openrac.common.database.stats.PostgresStatsDao;
import com.openrac.common.database.stats.StatsDao;
import com.openrac.common.net.packets.model.web.WebOperation;
import com.openrac.common.net.packets.model.web.WebReply;
import com.openrac.common.net.packets.model.web.WebRequest;
import com.openrac.common.system.constants.DatabaseConstants;

/**
 * Where this service keeps its data: the hub's PostgreSQL database, or without one an in-memory copy.
 * It also picks the Dao for what a memory hub keeps to itself.
 */

public final class Storage implements AutoCloseable {
    private static final String RETAINED = "ok";

    private final Sql sql;
    private final AutoCloseable database;
    private final AccountMirror mirror; // Null with PostgreSQL.
    private final HubMemory localHub; // Null with PostgreSQL, or when the hub runs elsewhere.
    private HubClient remoteHub; // Null unless a memory hub runs elsewhere.

    /**
     * Opens the database the environment names.
     */

    public Storage() {
        this(DatabaseConstants.URL, DatabaseConstants.USER, DatabaseConstants.PASSWORD);
    }

    /**
     * Opens a database. The hub alone migrates PostgreSQL.
     * @param url The database, blank for none.
     * @param user Its user.
     * @param password The user's password.
     */

    public Storage(String url, String user, String password) {
        if (!url.isBlank()) {
            Database shared = new Database(url, user, password, DatabaseConstants.POOL_SIZE, false);
            database = shared;
            sql = new Sql(shared.getPool());
            localHub = null;
            mirror = null;
            return;
        }

        MemoryDatabase memory = new MemoryDatabase();
        database = memory;
        sql = memory.getSql();
        localHub = HubMemory.find();
        mirror = new AccountMirror(sql, localHub);
        refresh();
    }

    /**
     * Closes every connection. An in-memory database is gone after this.
     */

    @Override
    public void close() {
        try {
            database.close();
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    /**
     * Copies what a memory hub changed since the last request.
     */

    public void refresh() {
        // With PostgreSQL both services read the same tables.
        if (mirror != null) mirror.refresh(false);
    }

    /**
     * Copies a change this service just asked the hub for, so its answer already shows it.
     */

    public void refreshImmediately() {
        if (mirror != null) mirror.refresh(true);
    }

    /**
     * Keeps a memory hub from releasing an idle name between a grant or ban and the next policy.
     * @param transaction The transaction with the grant or ban.
     * @param account The account it names.
     */

    public void retainAccount(Sql transaction, long account) {
        // Only names without a key expire, and PostgreSQL checks by itself.
        if (!isMemory() || !new PlayerDao(transaction).isReservation(account)) return;

        if (remoteHub != null) {
            WebReply reply = remoteHub.web(new WebRequest(WebOperation.RETAIN, account, 0, "", ""));
            if (!reply.result().equals(RETAINED)) throw ApiException.unavailable();
        } else if (hasLocalHub()) localHub.retainAccount(account);
    }

    /**
     * @param transaction The request's transaction.
     * @return The reported games.
     */

    public GameHistoryDao getGames(Sql transaction) {
        return isMemory() ? new MemoryGameHistoryDao(getMemoryStats()) : new PostgresGameHistoryDao(transaction);
    }

    /**
     * @param transaction The request's transaction.
     * @return The totals and ladders.
     */

    public StatsDao getStats(Sql transaction) {
        return isMemory() ? getMemoryStats() : new PostgresStatsDao(transaction);
    }

    /**
     * @param transaction The request's transaction.
     * @return The signed results.
     */

    public ResultDao getResults(Sql transaction) {
        // A memory hub elsewhere shares none, so its tables here stay empty.
        ResultDao results = localHub == null ? null : localHub.getResults();
        return results == null ? new PostgresResultDao(transaction) : results;
    }

    /**
     * @return Runs statements outside a transaction.
     */

    public Sql getSql() {
        return sql;
    }

    /**
     * @return Whether everything vanishes with the process.
     */

    public boolean isMemory() {
        return mirror != null;
    }

    /**
     * @param hub The link to a memory hub that runs elsewhere.
     */

    public void setRemoteHub(HubClient hub) {
        remoteHub = hub;
        mirror.setRemoteHub(hub);
    }

    /**
     * @return Whether a memory hub runs in this process.
     */

    private boolean hasLocalHub() {
        return localHub != null && localHub.isActive();
    }

    /**
     * @return A local hub's stats, or empty ones when the hub runs elsewhere.
     */

    private MemoryStatsDao getMemoryStats() {
        MemoryStatsDao stats = localHub == null ? null : localHub.getStats();
        return stats == null ? new MemoryStatsDao() : stats;
    }
}
