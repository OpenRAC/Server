package com.openrac.hub.database;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.database.accounts.AccountRow;
import com.openrac.common.database.reservations.ReservationDao;
import com.openrac.common.database.stats.FamilyLadderRow;
import com.openrac.common.database.stats.FamilyTotalsRow;
import com.openrac.common.database.stats.LadderPage;
import com.openrac.common.database.stats.LadderPosition;
import com.openrac.common.database.stats.StatsDao;
import com.openrac.common.database.stats.TotalsRow;
import com.openrac.common.net.packets.model.party.GameResult;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * What every kind of storage must do alike, so a hub without a database behaves as one with it does.
 */

public abstract class StorageContract {
    /**
     * @return The storage under test.
     */

    protected abstract HubStorage getStorage();

    /**
     * @return The stats under test, beside the same accounts.
     */

    protected abstract StatsDao getStats();

    /**
     * @param prefix The first letter of the name.
     * @return A name no earlier run has registered.
     */

    private static String newName(String prefix) {
        return prefix + UUID.randomUUID().toString().substring(0, 8);
    }

    @Nested
    @DisplayName("Account Tests")
    class AccountTests {

        @Test
        @DisplayName("A name registers once, in any case, and is found again")
        public void testAccounts() {
            String name = newName("T");
            AccountRow created = getStorage().getAccounts().insert(name, "hash");

            Assertions.assertNotNull(created);
            Assertions.assertNull(getStorage().getAccounts().insert(name.toLowerCase(), "other"));
            Assertions.assertEquals(created.id(), getStorage().getAccounts().find(name.toUpperCase()).id());
            Assertions.assertEquals("hash", getStorage().getAccounts().find(name).passwordHash());
            Assertions.assertNull(getStorage().getAccounts().find(newName("N")));

            getStorage().getAccounts().updateLogin(created.id());
        }

        @Test
        @DisplayName("A session is found until it expires or ends")
        public void testSessions() {
            AccountRow account = getStorage().getAccounts().insert(newName("S"), "hash");
            String token = UUID.randomUUID().toString();
            Instant now = Instant.now();

            getStorage().getSessions().insert(token, account.id(), now.plus(Duration.ofMinutes(5)));

            Assertions.assertEquals(account.id(), getStorage().getSessions().findAccount(token, now).id());
            Assertions.assertNull(getStorage().getSessions().findAccount(token, now.plus(Duration.ofMinutes(10))));

            getStorage().getSessions().delete(token);

            Assertions.assertNull(getStorage().getSessions().findAccount(token, now));

            getStorage().getSessions().deleteExpired(now);
        }

        @Test
        @DisplayName("Expired sessions are forgotten and live ones kept")
        public void testRemoveExpired() {
            AccountRow account = getStorage().getAccounts().insert(newName("E"), "hash");
            String expired = UUID.randomUUID().toString();
            String live = UUID.randomUUID().toString();
            Instant now = Instant.now();

            getStorage().getSessions().insert(expired, account.id(), now.minus(Duration.ofMinutes(1)));
            getStorage().getSessions().insert(live, account.id(), now.plus(Duration.ofMinutes(5)));
            getStorage().getSessions().deleteExpired(now);

            Assertions.assertNull(getStorage().getSessions().findAccount(expired, now.minus(Duration.ofMinutes(2))));
            Assertions.assertEquals(account.id(), getStorage().getSessions().findAccount(live, now).id());
        }

        @Test
        @DisplayName("A name reserved on the website has a credential and no key")
        public void testReservations() {
            ReservationDao reservations = getStorage().getReservations();
            String name = newName("W");
            AccountRow account = reservations.insert(name, "first");

            Assertions.assertEquals("first", reservations.findCredential(account.id()));
            Assertions.assertTrue(getStorage().getAccounts().findUnboundNames().contains(name));
            Assertions.assertTrue(reservations.signIn(account.id(), "first", Instant.now()));
        }
    }

    @Nested
    @DisplayName("Stats Tests")
    class StatsTests {

        @Test
        @DisplayName("A reported game adds to totals, and guests only get a line")
        public void testGames() {
            AccountRow account = getStorage().getAccounts().insert(newName("G"), "hash");
            GameResult.Player player = new GameResult.Player(account.id(), account.name(), 0, 4, 2, 100, true);
            GameResult.Player guest = new GameResult.Player(0L, "Guest", 1, 2, 4, 50, false);

            getStats().insertGame("Europe", "Box", new GameResult("rac3-pal-1", "Siege", 2, 41, 300, 0, List.of(player, guest)));
            getStats().insertGame("Europe", "Box", new GameResult("rac3-pal-1", "Siege", 2, 41, 300, 1, List.of(player)));

            Assertions.assertEquals(new TotalsRow(2, 2, 8, 4, 200), getStats().findTotals(account.id(), "rac3-pal-1"));
            Assertions.assertEquals(new TotalsRow(0, 0, 0, 0, 0), getStats().findTotals(account.id(), "rac1-60-1"));
            Assertions.assertEquals(new TotalsRow(0, 0, 0, 0, 0), getStats().findTotals(0L, "rac3-pal-1"));
        }

        @Test
        @DisplayName("A ladder sorts by the asked value and finds an account's position")
        public void testLadder() {
            String family = "test-" + UUID.randomUUID().toString().substring(0, 8);
            AccountRow high = getStorage().getAccounts().insert(newName("H"), "hash");
            AccountRow low = getStorage().getAccounts().insert(newName("L"), "hash");

            getStats().saveLadder(high, family, 0, new int[] { 1, 90 });
            getStats().saveLadder(low, family, 0, new int[] { 2, 10 });
            getStats().saveLadder(low, family, 0, new int[] { 2, 20 });

            LadderPage page = getStats().findLadderPage(family, 0, 1, true, 1, 10);

            Assertions.assertEquals(2, page.total());
            Assertions.assertEquals(high.id(), page.rows().getFirst().accountId());
            Assertions.assertEquals(high.name(), page.rows().getFirst().name());
            Assertions.assertEquals(20, page.rows().get(1).stats()[1]);
            Assertions.assertEquals(new LadderPosition(2, 2), getStats().findLadderPosition(low.id(), family, 0, 1, true));
            Assertions.assertEquals(new LadderPosition(1, 2), getStats().findLadderPosition(low.id(), family, 0, 1, false));
            Assertions.assertArrayEquals(new int[] { 2, 20 }, getStats().findLadder(low.id(), family, 0));
            Assertions.assertEquals(0, getStats().findLadderPage(family, 1, 1, true, 1, 10).total());
        }

        @Test
        @DisplayName("A page starts at its position and holds at most its count")
        public void testLadderPaging() {
            String family = "page-" + UUID.randomUUID().toString().substring(0, 8);

            for (int score = 1; score <= 5; score++) getStats().saveLadder(getStorage().getAccounts().insert(newName("P"), "hash"), family, 0, new int[] { score });

            LadderPage page = getStats().findLadderPage(family, 0, 0, true, 2, 2);

            Assertions.assertEquals(5, page.total());
            Assertions.assertEquals(2, page.rows().size());
            Assertions.assertEquals(2, page.rows().getFirst().position());
            Assertions.assertEquals(4, page.rows().getFirst().stats()[0]);
            Assertions.assertEquals(3, page.rows().get(1).stats()[0]);
        }

        @Test
        @DisplayName("Career bytes read back, are replaced whole, and read as none before a write")
        public void testCareer() {
            String family = "career-" + UUID.randomUUID().toString().substring(0, 8);
            AccountRow account = getStorage().getAccounts().insert(newName("C"), "hash");

            Assertions.assertNull(getStats().findCareer(account.id(), family));

            getStats().saveCareer(account.id(), family, new byte[] { 1, 2, 3 });
            getStats().saveCareer(account.id(), family, new byte[] { 4, 5 });

            Assertions.assertArrayEquals(new byte[] { 4, 5 }, getStats().findCareer(account.id(), family));
            Assertions.assertNull(getStats().findCareer(account.id(), "other-" + family));
        }

        @Test
        @DisplayName("Every family's totals and ladders are listed at once")
        public void testAllFamilies() {
            AccountRow account = getStorage().getAccounts().insert(newName("F"), "hash");
            GameResult.Player player = new GameResult.Player(account.id(), account.name(), 0, 4, 2, 100, true);

            for (String family : List.of("rac3-60-1", "rac1-60-1"))
                getStats().insertGame("Europe", "Box", new GameResult(family, "Siege", 2, 41, 300, 0, List.of(player)));

            getStats().saveLadder(account, "rac3-60-1", 1, new int[] {5});
            getStats().saveLadder(account, "rac3-60-1", 0, new int[] {3, 4});

            TotalsRow totals = new TotalsRow(1, 1, 4, 2, 100);

            Assertions.assertEquals(Set.of(new FamilyTotalsRow("rac1-60-1", totals), new FamilyTotalsRow("rac3-60-1", totals)),
                    Set.copyOf(getStats().findAllTotals(account.id())));
            Assertions.assertEquals(Map.of(0, "[3, 4]", 1, "[5]"), getStats().findAllLadders(account.id()).stream()
                    .collect(Collectors.toMap(FamilyLadderRow::type, row -> Arrays.toString(row.stats()))));
        }
    }
}
