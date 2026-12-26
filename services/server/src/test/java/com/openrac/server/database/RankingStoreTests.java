package com.openrac.server.database;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.SignedResults;
import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.model.results.SignedResult;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.directory.RecoveryWait;
import com.openrac.server.game.match.Profiles;

import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;

/**
 * A server's own ranking on disk, across restarts and deletions.
 */

@DisplayName("Ranking store")
class RankingStoreTests {
    private ServerKey key;

    @BeforeEach
    void before() throws Exception {
        key = TestKeys.create();
    }

    @Test
    @DisplayName("Persist the replica age mask even when the directory later changes")
    void testLocalWeights(@TempDir Path folder) {
        Profile fresh = new Profile(SignedResults.SECOND_KEY, 1, 20, Set.of(), "Fresh", "", "", 0, 0, false, RecoveryWait.empty, SignedResults.NOW / 1000 - 1);
        Path file = folder.resolve("results.mv");
        try (RankingStore store = new RankingStore(file, root -> root.equals(SignedResults.SECOND_KEY) ? fresh : Profiles.find(root))) {
            Assertions.assertTrue(store.save(SignedResults.create(key, UUID.randomUUID(), SignedResults.NOW, 8, 1)));
        }
        try (RankingStore store = new RankingStore(file, Profiles::find)) {
            Assertions.assertEquals(50, store.getRanking(OnlineGame.UP_YOUR_ARSENAL).getRank(10).points());
            Assertions.assertEquals(0, store.getRanking(OnlineGame.UP_YOUR_ARSENAL).getRank(10).wins());
        }
    }

    @Test
    @DisplayName("A deleted player's matches stay out for good")
    void testErasure(@TempDir Path folder) {
        SignedResult last = SignedResults.create(key, UUID.randomUUID(), SignedResults.NOW, 8, 1);
        Path file = folder.resolve("results.mv");
        try (RankingStore store = new RankingStore(file)) {
            Assertions.assertTrue(store.save(last));
            store.delete(20);
        }
        try (RankingStore store = new RankingStore(file)) {
            Assertions.assertNull(store.getResult(last.match().id()));
            Assertions.assertNull(store.getRanking(OnlineGame.UP_YOUR_ARSENAL).getRank(10));
            Assertions.assertFalse(store.save(last));
            Assertions.assertTrue(store.getWaiting(0, null, "", 10).isEmpty());
        }
    }
}
