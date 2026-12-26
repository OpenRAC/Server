package com.openrac.server.game.match;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.SignedResults;
import com.openrac.common.database.results.MemoryResultIndexDao;
import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.model.results.SignedResult;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.values.Receipt;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.ranking.ResultIndex;
import com.openrac.hub.ranking.TrustPolicy;
import com.openrac.server.database.RankingStore;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/**
 * Delivering a stored result to a hub that already has it.
 */

@DisplayName("Result outbox")
class ResultOutboxTests {
    private ServerKey key;
    private ResultIndex index;

    @BeforeEach
    void before() throws Exception {
        key = TestKeys.create();
        index = new ResultIndex(new MemoryResultIndexDao(), new TrustPolicy(key.publicKey()), Profiles::find);
    }

    @Test
    @DisplayName("Restart between hub commit and receipt")
    void testRestartBetweenHubCommitAndReceipt(@TempDir Path folder) {
        Path file = folder.resolve("results.mv");
        SignedResult signed = SignedResults.create(key, UUID.randomUUID(), SignedResults.NOW, 8, 1);
        try (RankingStore store = new RankingStore(file)) {
            Assertions.assertTrue(store.save(signed));
            Assertions.assertFalse(store.save(signed));
            Assertions.assertEquals(Receipt.STORED, index.accept(store.getWaiting(0, null, "", 1).getFirst().serialize(), 0, SignedResults.NOW));
        }
        // The retry must reproduce the exact bytes after a restart.
        EmbeddedChannel hub = new EmbeddedChannel();
        try (ResultOutbox outbox = new ResultOutbox(key, new RankingStore(file))) {
            outbox.connect(0, null, hub);
            outbox.acknowledge(0, hub, Receipt.DUPLICATE.ordinal(), HexFormat.of().parseHex(signed.signature()));
        }
        OutgoingPacket sent = hub.readOutbound();
        Assertions.assertNotNull(sent);
        Assertions.assertEquals(Packets.RESULTS.ordinal(), sent.toByteArray()[0]);
        Assertions.assertEquals(Receipt.DUPLICATE, index.accept(Arrays.copyOfRange(sent.toByteArray(), 2, sent.size()), 0, SignedResults.NOW));
        hub.finishAndReleaseAll();
        try (RankingStore store = new RankingStore(file)) {
            Assertions.assertEquals(index.getRanking(OnlineGame.UP_YOUR_ARSENAL).getRank(10), store.getRanking(OnlineGame.UP_YOUR_ARSENAL).getRank(10));
            Assertions.assertTrue(store.getWaiting(0, null, "", 10).isEmpty());
            Assertions.assertEquals(List.of(signed), store.getWaiting(10, null, "", 10));
            store.acknowledge(10, signed.signature());
            Assertions.assertEquals(List.of(signed), store.getWaiting(20, null, "", 10));
            Assertions.assertEquals(signed, store.getResult(signed.match().id()));
        }
    }

    @Test
    @DisplayName("A player gets the results of the game it is in, and the others once it switches")
    void testGames(@TempDir Path folder) {
        Path file = folder.resolve("results.mv");
        SignedResult arsenal = SignedResults.create(key, UUID.randomUUID(), SignedResults.NOW, 8, 1);
        SignedResult arena = SignedResults.createArena(key, UUID.randomUUID(), SignedResults.NOW, 8);

        try (RankingStore store = new RankingStore(file)) {
            Assertions.assertTrue(store.save(arsenal));
            Assertions.assertTrue(store.save(arena));
            // The hub takes both.
            Assertions.assertEquals(2, store.getWaiting(0, null, "", 10).size());
        }

        EmbeddedChannel first = new EmbeddedChannel();
        EmbeddedChannel second = new EmbeddedChannel();

        try (ResultOutbox outbox = new ResultOutbox(key, new RankingStore(file))) {
            outbox.connect(10, OnlineGame.DEADLOCKED, first);
            outbox.connect(10, OnlineGame.UP_YOUR_ARSENAL, second);
            outbox.acknowledge(10, second, Receipt.STORED.ordinal(), HexFormat.of().parseHex(arsenal.signature()));
        }

        Assertions.assertEquals(arena.match().id(), readOnly(first));
        Assertions.assertEquals(arsenal.match().id(), readOnly(second));

        try (RankingStore store = new RankingStore(file)) {
            Assertions.assertEquals(List.of(arena), store.getWaiting(10, null, "", 10));
        }
    }

    /**
     * @param link A player's connection.
     * @return The match of the only result it got.
     */

    private static UUID readOnly(EmbeddedChannel link) {
        OutgoingPacket sent = link.readOutbound();

        Assertions.assertNotNull(sent);
        Assertions.assertNull(link.readOutbound());
        link.finishAndReleaseAll();

        return SignedResult.read(Arrays.copyOfRange(sent.toByteArray(), 2, sent.size())).match().id();
    }
}
