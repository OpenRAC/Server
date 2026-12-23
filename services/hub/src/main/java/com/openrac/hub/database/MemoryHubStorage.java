package com.openrac.hub.database;

import com.openrac.common.database.accounts.MemoryAccountDao;
import com.openrac.common.database.accounts.MemoryAccountTables;
import com.openrac.common.database.accounts.MemorySessionDao;
import com.openrac.common.database.accounts.SessionDao;
import com.openrac.common.database.identity.IdentityDao;
import com.openrac.common.database.identity.MemoryIdentityDao;
import com.openrac.common.database.reservations.MemoryReservationDao;
import com.openrac.common.database.reservations.ReservationDao;
import com.openrac.common.database.social.FriendshipDao;
import com.openrac.common.database.social.HomeDao;
import com.openrac.common.database.social.MemoryHomeDao;

import java.util.List;

/**
 * The hub's accounts in memory, for a hub with no database: a LAN party or a private box. Everything
 * is gone when the hub stops. The tests use it too.
 */

public final class MemoryHubStorage implements HubStorage {
    private final MemoryAccountDao accounts;
    private final MemorySessionDao sessions;
    private final MemoryReservationDao reservations;
    private final MemoryIdentityDao identities;
    private final MemoryHomeDao homes = new MemoryHomeDao();

    /**
     * Creates empty storage.
     */

    public MemoryHubStorage() {
        MemoryAccountTables tables = new MemoryAccountTables();

        accounts = new MemoryAccountDao(tables);
        sessions = new MemorySessionDao(tables);
        reservations = new MemoryReservationDao(tables);
        identities = new MemoryIdentityDao(tables, sessions, reservations);
    }

    /**
     * @return The accounts, which local operators may list.
     */

    @Override
    public MemoryAccountDao getAccounts() {
        return accounts;
    }

    /**
     * @return The game's login sessions.
     */

    @Override
    public SessionDao getSessions() {
        return sessions;
    }

    /**
     * @return The names reserved on the website.
     */

    @Override
    public ReservationDao getReservations() {
        return reservations;
    }

    /**
     * @return The signed identity log.
     */

    @Override
    public IdentityDao getIdentities() {
        return identities;
    }

    /**
     * No old friendships ever reached a hub without a database.
     * @return None.
     */

    @Override
    public FriendshipDao getFriendships() {
        return List::of;
    }

    /**
     * @return The sealed social homes.
     */

    @Override
    public HomeDao getHomes() {
        return homes;
    }

    /**
     * @return Always true.
     */

    @Override
    public boolean isVolatile() {
        return true;
    }
}
