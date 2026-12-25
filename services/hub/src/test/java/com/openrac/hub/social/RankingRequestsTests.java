package com.openrac.hub.social;

import com.openrac.SignedResults;
import com.openrac.common.ranking.GameRankings;
import com.openrac.common.utils.auth.TestKeys;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.security.GeneralSecurityException;
import java.util.List;
import java.util.UUID;

/**
 * Checks what a launcher may ask of the verified ladder.
 */

public class RankingRequestsTests extends HomeFixture {

    @Nested
    @DisplayName("Query Tests")
    class QueryTests {

        @Test
        @DisplayName("Index requests bound page and column numbers before lookup")
        public void testBounds() {
            for (String bad : List.of("3 0 3 1 1 33", "3 0 3 1 0 32", "4 0 100 1 1 1", "1 3 0 0 1 1", "3 0 0 1 1 1 rac2"))
                Assertions.assertThrows(IllegalArgumentException.class, () -> RankingRequests.query(bad, null));

            refuse(signed(device, "receipt", now, "00"));
        }

        @Test
        @DisplayName("A request may name its game, and means Up Your Arsenal without one")
        public void testGames() throws GeneralSecurityException {
            GameRankings rankings = new GameRankings(root -> root);

            rankings.rebuild(List.of(SignedResults.createArena(TestKeys.create(), UUID.randomUUID(), SignedResults.NOW, 6).match()), match -> 0);

            // The page starts with how many accounts the ladder holds.
            Assertions.assertTrue(RankingRequests.query("3 0 0 1 1 1", rankings).startsWith("00000000"));
            Assertions.assertTrue(RankingRequests.query("3 0 0 1 1 1 rac3", rankings).startsWith("00000000"));
            Assertions.assertTrue(RankingRequests.query("3 0 0 1 1 1 rac4", rankings).startsWith("00000002"));
        }
    }
}
