package com.openrac.hub.database;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.database.Database;
import com.openrac.common.database.Sql;
import com.openrac.common.database.results.MemoryResultIndexDao;
import com.openrac.common.database.results.PostgresResultIndexDao;
import com.openrac.common.database.results.ResultIndexDao;
import com.openrac.common.database.results.ResultReceiptRow;
import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.model.results.HostElection;
import com.openrac.common.model.results.Match;
import com.openrac.common.model.results.RosterEntry;
import com.openrac.common.model.results.Score;
import com.openrac.common.model.results.Seat;
import com.openrac.common.model.results.SignedResult;
import com.openrac.common.net.packets.values.Participation;
import com.openrac.common.net.packets.values.Receipt;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.directory.RecoveryWait;
import com.openrac.hub.ranking.ResultIndex;
import com.openrac.hub.ranking.TrustPolicy;

import java.security.GeneralSecurityException;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Takes signed results in and out of both kinds of index: BYTEA, unique match ids and lasting deletion,
 * independent of the reported ladders.
 */

@DisplayName("Result Index Storage")
public class ResultIndexDaoTests {
    private static final String FIRST = "01".repeat(32);
    private static final String SECOND = "02".repeat(32);

    private final long now = System.currentTimeMillis();
    private TestKeys key;

    /**
     * Gives the region that signs results a key.
     * @throws GeneralSecurityException If the key cannot be created.
     */

    @BeforeEach
    public void createKey() throws GeneralSecurityException {
        key = TestKeys.create();
    }

    /**
     * @param root A player's key.
     * @return The player.
     */

    private static Profile findProfile(String root) {
        return new Profile(root, 1, root.equals(FIRST) ? 1 : 2, Set.of(), "Player", "", "", 0, 0, false, RecoveryWait.empty);
    }

    /**
     * @param id The match.
     * @param map The map it was played on.
     * @return A signed match between both players, without a point.
     */

    private byte[] sign(UUID id, int map) {
        List<RosterEntry> roster = List.of(new RosterEntry(new Seat(0, 0, 0, -1, 1, FIRST), 55_000, Participation.PRESENT, Score.ZERO),
                new RosterEntry(new Seat(1, 1, 0, -1, 2, SECOND), 55_000, Participation.PRESENT, Score.ZERO));
        Match match = new Match(id, key.publicKey(), map, 2, 0, true, 0, now - 60_000, now, List.of(new HostElection(0, 0)), 1, 0, 0, -1, roster);

        return new SignedResult(match, key.sign(SignedResult.createBody(match))).serialize();
    }

    /**
     * Stores a match, delivers it again, contradicts it, and deletes one of its players.
     * @param results An empty index.
     */

    private void checkLifecycle(ResultIndexDao results) {
        TrustPolicy policy = new TrustPolicy(key.publicKey());
        UUID id = UUID.randomUUID();
        byte[] envelope = sign(id, 41);

        Assertions.assertEquals(Receipt.STORED, new ResultIndex(results, policy, ResultIndexDaoTests::findProfile).accept(envelope, 0, now));

        ResultIndex recovered = new ResultIndex(results, policy, ResultIndexDaoTests::findProfile);

        Assertions.assertEquals(40, recovered.getRanking(OnlineGame.UP_YOUR_ARSENAL).getRank(1).points());
        Assertions.assertEquals(Receipt.DUPLICATE, recovered.accept(envelope, 1, now));
        Assertions.assertEquals(Receipt.DUPLICATE, recovered.accept(envelope, 1, now + 1));
        Assertions.assertEquals(Receipt.CONFLICT, recovered.accept(sign(id, 42), 0, now));

        List<ResultReceiptRow> receipts = results.findReceipts(id, 10, 0);

        Assertions.assertEquals(3, receipts.size());
        Assertions.assertEquals(4, receipts.stream().mapToLong(ResultReceiptRow::count).sum());
        Assertions.assertEquals(1, results.countConflicts(id));
        Assertions.assertArrayEquals(envelope, results.find(id).envelope());
        Assertions.assertEquals(1, results.findAll(10, 0).size());
        Assertions.assertEquals(40, results.findRanking(1, SignedResult.FAMILY).points());
        Assertions.assertEquals(2, results.findRanking(1, SignedResult.FAMILY).total());

        recovered.deleteAccount(2);

        Assertions.assertTrue(results.findReceipts(id, 10, 0).isEmpty());
        Assertions.assertEquals(Receipt.DELETED, new ResultIndex(results, policy, ResultIndexDaoTests::findProfile).accept(envelope, 1, now));
        Assertions.assertNull(results.findRanking(1, SignedResult.FAMILY));
        Assertions.assertNull(results.findRanking(2, SignedResult.FAMILY));
        Assertions.assertNull(results.find(id));
        Assertions.assertTrue(results.findAll().isEmpty());
        Assertions.assertTrue(results.findWeights().isEmpty());
        Assertions.assertEquals(Set.of(id), results.findDeletedMatches());
        Assertions.assertEquals(Set.of(2L), results.findDeletedAccounts());
    }

    @Nested
    @DisplayName("Memory Tests")
    class MemoryTests {

        @Test
        @DisplayName("Signed results survive rebuild and deletion")
        public void testLifecycle() {
            checkLifecycle(new MemoryResultIndexDao());
        }
    }

    @Nested
    @DisplayName("Postgres Tests")
    class PostgresTests {

        @Test
        @DisplayName("Signed results survive rebuild and deletion")
        public void testLifecycle() {
            String schema = "results_" + UUID.randomUUID().toString().replace("-", "");

            try (Database database = TestDatabase.open()) {
                Sql main = new Sql(database.getPool());

                main.update("CREATE SCHEMA " + schema);

                try (Database isolated = TestDatabase.open(schema, true)) {
                    Sql sql = new Sql(isolated.getPool());

                    checkLifecycle(new PostgresResultIndexDao(sql));

                    // Nothing about the deleted match is left behind.
                    for (String table : List.of("result_receipts", "verified_rankings", "signed_results"))
                        Assertions.assertEquals(0, sql.queryOne("SELECT COUNT(*) FROM " + table, row -> row.getInt(1)).intValue());
                } finally {
                    main.update("DROP SCHEMA " + schema + " CASCADE");
                }
            }
        }
    }
}
