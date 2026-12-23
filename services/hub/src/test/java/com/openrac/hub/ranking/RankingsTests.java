package com.openrac.hub.ranking;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.SignedResults;
import com.openrac.common.model.results.Match;
import com.openrac.common.ranking.Rank;
import com.openrac.common.ranking.Rankings;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.directory.RecoveryWait;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.LongStream;

/**
 * What a win is worth against the same player, and against one with a new key.
 */

@DisplayName("Rankings")
class RankingsTests {
    private ServerKey key;

    @BeforeEach
    void before() throws Exception {
        key = TestKeys.create();
    }

    @Test
    @DisplayName("Half wins accumulate until the third pairing and old results keep their weights")
    void testYoungKeys() {
        List<Match> games = LongStream.range(0, 3)
                .mapToObj(i -> SignedResults.create(key, UUID.randomUUID(), SignedResults.NOW + i, 8, 1).match()).toList();
        Rankings legacy = Rankings.rebuild(games, ignored -> null);
        Assertions.assertEquals(125, legacy.getRank(10).points());
        Assertions.assertEquals(3, legacy.getRank(10).wins());
        Profile fresh = new Profile(SignedResults.SECOND_KEY, 1, 20, Set.of(), "Fresh", "", "", 0, 0, false, RecoveryWait.empty, SignedResults.NOW / 1000 - 604799);
        int mask = ResultIndex.getYoungSlots(games.getFirst(), root -> root.equals(SignedResults.SECOND_KEY) ? fresh : Profiles.find(root));
        Assertions.assertEquals(1 << 23, mask);
        Assertions.assertFalse(fresh.isYounger(SignedResults.NOW / 1000 + 1, 604800));
        Rankings weighted = Rankings.rebuild(games, ignored -> mask);
        Assertions.assertEquals(74, weighted.getRank(10).points());
        Assertions.assertEquals(1, weighted.getRank(10).wins());
        Assertions.assertEquals(0, Rankings.rebuild(games.subList(0, 1), ignored -> mask).getRank(10).wins());
    }

    @Test
    @DisplayName("Mode changes keep the daily pairing count while legacy boards keep their totals")
    void testCrossMode() {
        Match first = SignedResults.create(key, UUID.randomUUID(), SignedResults.NOW, 8, 1).match();
        Match second = SignedResults.create(key, UUID.randomUUID(), SignedResults.NOW + 1, 8, 1).match();
        Match third = new Match(UUID.randomUUID(), second.issuer(), second.map(), 1, second.rules(), second.individual(), second.limit(),
                second.start() + 1, second.end() + 1, second.hosts(), second.reason(), second.blue(), second.red(), second.winner(), second.roster());
        List<Match> games = List.of(first, second, third);
        Rank rank = Rankings.rebuild(games, game -> game == third ? 0 : null, 1).getRank(10);
        Assertions.assertEquals(1, rank.games());
        Assertions.assertEquals(0, rank.wins());
        Assertions.assertEquals(25, rank.points());
        Assertions.assertEquals(100, Rankings.rebuild(games, game -> null, 1).getRank(10).points());
        Match tomorrow = SignedResults.create(key, UUID.randomUUID(), SignedResults.NOW + 86_400_000, 8, 1).match();
        Assertions.assertEquals(3, Rankings.rebuild(List.of(first, second, third, tomorrow)).getRank(10).wins());
    }
}
