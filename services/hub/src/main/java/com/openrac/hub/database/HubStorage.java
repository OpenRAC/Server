package com.openrac.hub.database;

import com.openrac.common.database.accounts.AccountDao;
import com.openrac.common.database.accounts.SessionDao;
import com.openrac.common.database.identity.IdentityDao;
import com.openrac.common.database.reservations.ReservationDao;
import com.openrac.common.database.social.FriendshipDao;
import com.openrac.common.database.social.HomeDao;

/**
 * Everything the hub keeps about accounts, one Dao per table family. A password login and the change
 * that hands the same account to a key both lock the storage itself, so only one of them wins.
 */

public interface HubStorage {
    /**
     * @return The accounts.
     */

    AccountDao getAccounts();

    /**
     * @return The game's login sessions.
     */

    SessionDao getSessions();

    /**
     * @return The names reserved on the website.
     */

    ReservationDao getReservations();

    /**
     * @return The signed identity log.
     */

    IdentityDao getIdentities();

    /**
     * @return The friendships from before player keys.
     */

    FriendshipDao getFriendships();

    /**
     * @return The sealed social homes.
     */

    HomeDao getHomes();

    /**
     * @return Whether everything is gone when the hub stops.
     */

    boolean isVolatile();
}
