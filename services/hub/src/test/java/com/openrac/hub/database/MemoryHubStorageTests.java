package com.openrac.hub.database;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.database.accounts.AccountRow;
import com.openrac.common.database.reservations.ReservationDao;
import com.openrac.common.database.stats.MemoryStatsDao;
import com.openrac.common.database.stats.StatsDao;

import java.time.Instant;

/**
 * Runs the storage of a hub without a database.
 */

@DisplayName("Memory Storage")
public class MemoryHubStorageTests extends StorageContract {
    private final HubStorage storage = new MemoryHubStorage();
    private final StatsDao stats = new MemoryStatsDao();

    /**
     * @return Storage in memory, empty for each test.
     */

    @Override
    protected HubStorage getStorage() {
        return storage;
    }

    /**
     * @return Stats in memory, empty for each test.
     */

    @Override
    protected StatsDao getStats() {
        return stats;
    }

    @Nested
    @DisplayName("Website Tests")
    class WebsiteTests {

        @Test
        @DisplayName("Only the current website password signs in")
        public void testCredential() {
            ReservationDao reservations = storage.getReservations();
            AccountRow account = reservations.insert("Clank", "first");
            Instant now = Instant.now();

            reservations.updateCredential(account.id(), "second", now);

            Assertions.assertFalse(reservations.signIn(account.id(), "first", now));
            Assertions.assertTrue(reservations.signIn(account.id(), "second", now));
        }
    }
}
