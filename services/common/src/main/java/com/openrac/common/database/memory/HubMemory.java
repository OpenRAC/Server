package com.openrac.common.database.memory;

import com.openrac.common.database.accounts.StoredAccount;
import com.openrac.common.database.results.ResultDao;
import com.openrac.common.database.stats.MemoryStatsDao;

import java.util.List;
import java.util.ServiceLoader;

/**
 * What a hub without a database keeps, for an API running in the same process. The hub provides it as
 * a service, so nothing else needs to know the hub's classes.
 */

public interface HubMemory {
    /**
     * @return The hub in this process, or null when none is installed here.
     */

    static HubMemory find() {
        return ServiceLoader.load(HubMemory.class).findFirst().orElse(null);
    }

    /**
     * @return Whether the hub keeps its accounts here rather than in a database.
     */

    boolean isActive();

    /**
     * @return Every account, in any order.
     */

    List<StoredAccount> findAccounts();

    /**
     * @return Every signed claim, rename and recovery, oldest first.
     */

    List<String> findIdentityLog();

    /**
     * Keeps a name reserved on the website from expiring before the next policy names it.
     * @param accountId An account staff just gave a role or a ban.
     */

    void retainAccount(long accountId);

    /**
     * @return The reported games and totals.
     */

    MemoryStatsDao getStats();

    /**
     * @return The signed results, or null while the hub accepts none.
     */

    ResultDao getResults();
}
