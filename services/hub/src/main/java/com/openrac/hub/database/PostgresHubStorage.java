package com.openrac.hub.database;

import com.openrac.common.database.Sql;
import com.openrac.common.database.accounts.AccountDao;
import com.openrac.common.database.accounts.PostgresAccountDao;
import com.openrac.common.database.accounts.PostgresSessionDao;
import com.openrac.common.database.accounts.SessionDao;
import com.openrac.common.database.identity.IdentityDao;
import com.openrac.common.database.identity.PostgresIdentityDao;
import com.openrac.common.database.reservations.PostgresReservationDao;
import com.openrac.common.database.reservations.ReservationDao;
import com.openrac.common.database.social.FriendshipDao;
import com.openrac.common.database.social.HomeDao;
import com.openrac.common.database.social.PostgresFriendshipDao;
import com.openrac.common.database.social.PostgresHomeDao;

/**
 * The hub's accounts in PostgreSQL, in the tables the migrations create.
 */

public final class PostgresHubStorage implements HubStorage {
    private final AccountDao accounts;
    private final SessionDao sessions;
    private final ReservationDao reservations;
    private final IdentityDao identities;
    private final FriendshipDao friendships;
    private final HomeDao homes;

    /**
     * Creates the storage.
     * @param sql The runner on the database's pool.
     */

    public PostgresHubStorage(Sql sql) {
        accounts = new PostgresAccountDao(sql);
        sessions = new PostgresSessionDao(sql);
        reservations = new PostgresReservationDao(sql);
        identities = new PostgresIdentityDao(sql);
        friendships = new PostgresFriendshipDao(sql);
        homes = new PostgresHomeDao(sql);
    }

    /**
     * @return The accounts.
     */

    @Override
    public AccountDao getAccounts() {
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
     * @return The friendships from before player keys.
     */

    @Override
    public FriendshipDao getFriendships() {
        return friendships;
    }

    /**
     * @return The sealed social homes.
     */

    @Override
    public HomeDao getHomes() {
        return homes;
    }

    /**
     * @return Always false.
     */

    @Override
    public boolean isVolatile() {
        return false;
    }
}
