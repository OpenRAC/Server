package com.openrac.hub.database;

import com.openrac.common.database.accounts.StoredAccount;
import com.openrac.common.database.memory.HubMemory;
import com.openrac.common.database.results.ResultDao;
import com.openrac.common.database.stats.MemoryStatsDao;
import com.openrac.hub.controllers.AccountController;
import com.openrac.hub.controllers.RankingController;
import com.openrac.hub.controllers.StatsController;

import java.util.List;

/**
 * Shares the running hub's memory with an API in the same process, which finds it as a service.
 */

public final class LocalHubMemory implements HubMemory {
    /**
     * @return Whether the hub keeps its accounts here rather than in a database.
     */

    @Override
    public boolean isActive() {
        return AccountController.getStorage().isVolatile();
    }

    /**
     * @return Every account, in any order.
     */

    @Override
    public List<StoredAccount> findAccounts() {
        return ((MemoryHubStorage) AccountController.getStorage()).getAccounts().findAll();
    }

    /**
     * @return Every signed claim, rename and recovery, oldest first.
     */

    @Override
    public List<String> findIdentityLog() {
        return AccountController.getStorage().getIdentities().findEntries();
    }

    /**
     * Keeps a name reserved on the website from expiring before the next policy names it.
     * @param accountId An account staff just gave a role or a ban.
     */

    @Override
    public void retainAccount(long accountId) {
        AccountController.getStorage().getReservations().protect(accountId);
    }

    /**
     * @return The reported games and totals.
     */

    @Override
    public MemoryStatsDao getStats() {
        return StatsController.getMemory();
    }

    /**
     * @return The signed results, or null while the hub accepts none.
     */

    @Override
    public ResultDao getResults() {
        return RankingController.isActive() ? RankingController.getIndex().getResults() : null;
    }
}
