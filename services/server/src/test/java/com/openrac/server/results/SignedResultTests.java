package com.openrac.server.results;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.TestKeys;
import com.openrac.hub.Background;
import com.openrac.hub.accounts.Account;
import com.openrac.hub.accounts.identity.Profile;
import com.openrac.hub.accounts.identity.RecoveryWait;
import com.openrac.hub.indexer.Ingest;
import com.openrac.hub.indexer.Rankings;
import com.openrac.hub.indexer.TrustPolicy;
import com.openrac.hub.stats.StatsController;
import com.openrac.hub.stats.StatsStore;
import com.openrac.identity.ServerKey;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Opcodes.Participation;
import com.openrac.net.packets.Opcodes.Receipt;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.results.SignedResult;
import com.openrac.results.SignedResult.Host;
import com.openrac.results.SignedResult.Match;
import com.openrac.results.SignedResult.Row;
import com.openrac.results.SignedResult.Score;
import com.openrac.results.SignedResult.Seat;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Tests real Ed25519 envelopes, projection and crash recovery with no running service. */
@DisplayName("Signed Result")
class SignedResultTests {
    private static final long NOW = 1_760_000_000_000L;
    private static final String A = "12".repeat(32), B = "34".repeat(32);
    private ServerKey key;
    private Ingest index;

    private Profile profile(String root) {
        if (!root.equals(A) && !root.equals(B)) return null;
        return new Profile(root, 1, root.equals(A) ? 10 : 20, Set.of(), root.equals(A) ? "Ratchet" : "Clank",
                "", "", 0, 0, false, RecoveryWait.empty);
    }

    @BeforeEach
    void before() throws Exception {
        key = TestKeys.create();
        index = new Ingest(null, new TrustPolicy(key.publicKey()), this::profile);
    }

    private SignedResult result(UUID id, long end, int kills, int winner) {
        Match match = new Match(id, key.publicKey(), 41, 2, 0, true, 5, end - 60_000, end, List.of(new Host(4, 1)), 1, 0, 0, winner,
                List.of(new Row(new Seat(1, 1, 0, -1, 10, A), 45_000, Participation.PRESENT, new Score(kills, 3, 0, 0, 0, 0)),
                        new Row(new Seat(10, 1, 1, -1, 0, SignedResult.GUEST), 45_000, Participation.PRESENT, Score.ZERO),
                        new Row(new Seat(23, 3, 0, -1, 20, B), 44_000, Participation.PRESENT, new Score(3, kills, 1, 9, 8, 7))));
        return new SignedResult(match, key.sign(match.body()));
    }

    @Test
    @DisplayName("Resubmission and conflicting uploads")
    void testResubmissionAndConflictingUploads() {
        UUID id = UUID.randomUUID();
        SignedResult signed = result(id, NOW, 8, 1);
        byte[] bytes = signed.bytes();
        Assertions.assertEquals(signed, SignedResult.read(bytes));
        Assertions.assertEquals(Receipt.REJECTED, index.accept(bytes, 99, NOW));
        Assertions.assertEquals(Receipt.STORED, index.accept(bytes, 10, NOW));
        Assertions.assertEquals(Receipt.DUPLICATE, index.accept(bytes, 0, NOW));
        Assertions.assertEquals(Receipt.DUPLICATE, index.accept(bytes, 20, NOW));
        Assertions.assertEquals(Receipt.CONFLICT, index.accept(result(id, NOW, 9, 1).bytes(), 0, NOW));
        Assertions.assertNull(index.rank(0));
        Assertions.assertEquals(1, index.rank(10).wins());
        Assertions.assertEquals(100, index.rank(10).points());
        Assertions.assertEquals(8, index.rank(20).deaths());
        Assertions.assertEquals(2, index.position(20, 0, true).position());
        StatsStore.LadderRow row = index.page(0, true, 1, 1).rows().getFirst();
        Assertions.assertEquals("Ratchet", row.name());
        Assertions.assertEquals(100, row.stats().length);
        Assertions.assertEquals(8, row.stats()[3]);
        Assertions.assertEquals(1, index.results().size());
    }

    private InputBuffer answer(EmbeddedChannel link, Opcodes.Stats op) {
        OutgoingPacket reply = link.readOutbound();
        InputBuffer payload = new InputBuffer(reply.toByteArray());
        Assertions.assertEquals(Packets.STATS.ordinal(), payload.readUnsignedByte());
        Assertions.assertEquals(op.ordinal(), payload.readUnsignedByte());
        return payload;
    }

    @Test
    @DisplayName("Verified medius reads ignore client written ladders")
    void testVerifiedMediusReadsIgnoreClientWrittenLadders() {
        Background.setExecutor(Runnable::run);
        EmbeddedChannel modern = new EmbeddedChannel(), legacy = new EmbeddedChannel();
        String family = SignedResult.FAMILY;
        Assertions.assertEquals(Receipt.STORED, index.accept(result(UUID.randomUUID(), NOW, 8, 1).bytes(), 0, NOW));
        StatsController.verified(modern, index);
        OutgoingPacket announcement = modern.readOutbound();
        Assertions.assertArrayEquals(new byte[]{(byte) Packets.RESULTS.ordinal(), (byte) Opcodes.Results.INDEX.ordinal(), Opcodes.RESULT_SCHEMA},
                announcement.toByteArray());
        StatsController.writeLadder(modern, new Account(10, "Ratchet", ""), family, 0, new int[]{9999});
        answer(modern, Opcodes.Stats.LADDER_WRITE);
        for (EmbeddedChannel link : List.of(legacy, modern)) {
            StatsController.readLadder(link, family, 10, 0);
            InputBuffer row = answer(link, Opcodes.Stats.LADDER_READ);
            Assertions.assertEquals(10, row.readLong());
            Assertions.assertEquals(0, row.readInt());
            Assertions.assertEquals(link == legacy ? 1 : 100, row.readUnsignedByte());
            Assertions.assertEquals(link == legacy ? 9999 : 100, row.readInt());
        }
        StatsController.page(modern, family, 0, 0, true, 1, 1);
        InputBuffer page = answer(modern, Opcodes.Stats.LADDER_PAGE);
        Assertions.assertEquals(2, page.readInt());
        Assertions.assertEquals(1, page.readUnsignedByte());
        Assertions.assertEquals(1, page.readInt());
        Assertions.assertEquals(10, page.readLong());
        Assertions.assertEquals("Ratchet", page.readString());
        Assertions.assertEquals(100, page.readUnsignedByte());
        Assertions.assertEquals(100, page.readInt());
        StatsController.position(modern, family, 20, 0, 0, true);
        InputBuffer position = answer(modern, Opcodes.Stats.LADDER_POSITION);
        Assertions.assertEquals(20, position.readLong());
        Assertions.assertEquals(2, position.readInt());
        Assertions.assertEquals(2, position.readInt());
        modern.finishAndReleaseAll();
        legacy.finishAndReleaseAll();
    }

    @Test
    @DisplayName("Forgery bad shape identity plausibility and key history")
    void testForgeryBadShapeIdentityPlausibilityAndKeyHistory() {
        SignedResult valid = result(UUID.randomUUID(), NOW, 8, 1);
        byte[] bytes = valid.bytes();
        for (int n = 0; n < bytes.length; n++) Assertions.assertEquals(Receipt.REJECTED, index.accept(Arrays.copyOf(bytes, n), 0, NOW));
        Assertions.assertEquals(Receipt.REJECTED, index.accept(Arrays.copyOf(bytes, bytes.length + 1), 0, NOW));
        bytes[bytes.length - 1] ^= 1;
        Assertions.assertEquals(Receipt.REJECTED, index.accept(bytes, 0, NOW));
        Assertions.assertEquals(Receipt.REJECTED, index.accept(result(UUID.randomUUID(), NOW, 8, 23).bytes(), 0, NOW));
        Assertions.assertEquals(Receipt.REJECTED, index.accept(result(UUID.randomUUID(), NOW, 500, 1).bytes(), 0, NOW));
        Assertions.assertEquals(Receipt.REJECTED, index.accept(result(UUID.randomUUID(), NOW + 60_001, 8, 1).bytes(), 0, NOW));
        Assertions.assertEquals(Receipt.REJECTED, new Ingest(null, new TrustPolicy(key.publicKey()), ignored -> profile(A)).accept(valid.bytes(), 0, NOW));
        Assertions.assertEquals(Receipt.UNTRUSTED, new Ingest(null, new TrustPolicy(""), this::profile).accept(valid.bytes(), 0, NOW));
        TrustPolicy history = new TrustPolicy(key.publicKey() + "@" + (NOW - 60_000) + "@" + (NOW + 1));
        Ingest rotated = new Ingest(null, history, this::profile);
        Assertions.assertEquals(Receipt.STORED, rotated.accept(valid.bytes(), 0, NOW));
        Assertions.assertEquals(Receipt.UNTRUSTED, rotated.accept(result(UUID.randomUUID(), NOW + 1, 8, 1).bytes(), 0, NOW));
        Assertions.assertEquals(Receipt.UNTRUSTED, rotated.accept(result(UUID.randomUUID(), NOW - 1, 8, 1).bytes(), 0, NOW));
        Assertions.assertTrue(index.results().isEmpty());
    }

    @Test
    @DisplayName("Mode specific targets and winner are required")
    void testModeSpecificTargetsAndWinnerAreRequired() {
        List<Row> seats = List.of(new Row(new Seat(1, 0, 0, 0, 10, A), 45_000, Participation.PRESENT, new Score(6, 2, 1, 0, 0, 0)),
                new Row(new Seat(2, 1, 0, 1, 20, B), 45_000, Participation.PRESENT, new Score(2, 6, 0, 0, 0, 0)));
        for (int mode = 0; mode < 3; mode++) {
            int reason = mode == 2 ? 2 : mode + 3;
            for (int winner : List.of(0, 1)) {
                Match match = new Match(UUID.randomUUID(), key.publicKey(), 42, mode, 0x12345678, false, mode == 0 ? 0 : 5,
                        NOW - 60_000, NOW, List.of(new Host(1, 0)), reason, mode == 1 ? 5 : 0, 0, winner, seats);
                Assertions.assertEquals(mode == 0 || winner == 0, match.plausible(NOW));
                SignedResult candidate = new SignedResult(match, key.sign(match.body()));
                Assertions.assertEquals(mode == 0 || winner == 0 ? Receipt.STORED : Receipt.REJECTED, index.accept(candidate.bytes(), 0, NOW));
            }
        }
    }

    @Test
    @DisplayName("Half wins accumulate until the third pairing and old results keep their weights")
    void youngKeys() {
        List<Match> games = java.util.stream.LongStream.range(0, 3)
                .mapToObj(i -> result(UUID.randomUUID(), NOW + i, 8, 1).match()).toList();
        Rankings legacy = Rankings.rebuild(games, ignored -> null);
        Assertions.assertEquals(125, legacy.get(10).points());
        Assertions.assertEquals(3, legacy.get(10).wins());
        Profile fresh = new Profile(B, 1, 20, Set.of(), "Fresh", "", "", 0, 0, false, RecoveryWait.empty, NOW / 1000 - 604799);
        int mask = Rankings.youngSlots(games.getFirst(), root -> root.equals(B) ? fresh : profile(root));
        Assertions.assertEquals(1 << 23, mask);
        Assertions.assertFalse(fresh.younger(NOW / 1000 + 1, 604800));
        Rankings weighted = Rankings.rebuild(games, ignored -> mask);
        Assertions.assertEquals(74, weighted.get(10).points());
        Assertions.assertEquals(1, weighted.get(10).wins());
        Assertions.assertEquals(0, Rankings.rebuild(games.subList(0, 1), ignored -> mask).get(10).wins());
    }

    @Test
    @DisplayName("Mode changes keep the daily pairing count while legacy boards keep their totals")
    void crossMode() {
        Match a = result(UUID.randomUUID(), NOW, 8, 1).match();
        Match b = result(UUID.randomUUID(), NOW + 1, 8, 1).match();
        Match c = new Match(UUID.randomUUID(), b.issuer(), b.map(), 1, b.rules(), b.individual(), b.limit(),
                b.start() + 1, b.end() + 1, b.hosts(), b.reason(), b.blue(), b.red(), b.winner(), b.roster());
        List<Match> games = List.of(a, b, c);
        Rankings.Rank rank = Rankings.rebuild(games, game -> game == c ? 0 : null, 1).get(10);
        Assertions.assertEquals(1, rank.games());
        Assertions.assertEquals(0, rank.wins());
        Assertions.assertEquals(25, rank.points());
        Assertions.assertEquals(100, Rankings.rebuild(games, game -> null, 1).get(10).points());
        Match tomorrow = result(UUID.randomUUID(), NOW + 86_400_000, 8, 1).match();
        Assertions.assertEquals(3, Rankings.rebuild(List.of(a, b, c, tomorrow)).get(10).wins());
    }

    @Test
    @DisplayName("Persist the replica age mask even when the directory later changes")
    void localWeights(@TempDir Path folder) {
        Profile fresh = new Profile(B, 1, 20, Set.of(), "Fresh", "", "", 0, 0, false, RecoveryWait.empty, NOW / 1000 - 1);
        Path file = folder.resolve("results.mv");
        try (RankingStore store = new RankingStore(file, root -> root.equals(B) ? fresh : profile(root))) {
            Assertions.assertTrue(store.save(result(UUID.randomUUID(), NOW, 8, 1)));
        }
        try (RankingStore store = new RankingStore(file, this::profile)) {
            Assertions.assertEquals(50, store.rank(10).points());
            Assertions.assertEquals(0, store.rank(10).wins());
        }
    }

    @Test
    @DisplayName("Repeats late arrival rebuild and erasure")
    void testRepeatsLateArrivalRebuildAndErasure(@TempDir Path folder) {
        SignedResult last = result(UUID.randomUUID(), NOW, 8, 1);
        Assertions.assertEquals(Receipt.STORED, index.accept(last.bytes(), 0, NOW));
        for (int offset = 1; offset <= 2; offset++)
            Assertions.assertEquals(Receipt.STORED, index.accept(result(UUID.randomUUID(), NOW - 60_000 * offset, 8, 1).bytes(), 0, NOW));
        Rankings.Rank rank = index.rank(10);
        Assertions.assertEquals(150, rank.points());
        Assertions.assertEquals(2, rank.wins());
        index.rebuild();
        Assertions.assertEquals(rank, index.rank(10));
        index.delete(20);
        Assertions.assertTrue(index.results().isEmpty());
        Assertions.assertNull(index.rank(10));
        Assertions.assertEquals(Receipt.DELETED, index.accept(last.bytes(), 10, NOW));
        Assertions.assertEquals(Receipt.DELETED, index.accept(result(UUID.randomUUID(), NOW, 8, 1).bytes(), 0, NOW));

        Path file = folder.resolve("results.mv");
        try (RankingStore store = new RankingStore(file)) {
            Assertions.assertTrue(store.save(last));
            store.delete(20);
        }
        try (RankingStore store = new RankingStore(file)) {
            Assertions.assertNull(store.result(last.match().id()));
            Assertions.assertNull(store.rank(10));
            Assertions.assertFalse(store.save(last));
            Assertions.assertTrue(store.pending(0, "", 10).isEmpty());
        }
    }

    @Test
    @DisplayName("Restart between hub commit and receipt")
    void testRestartBetweenHubCommitAndReceipt(@TempDir Path folder) {
        Path file = folder.resolve("results.mv");
        SignedResult signed = result(UUID.randomUUID(), NOW, 8, 1);
        try (RankingStore store = new RankingStore(file)) {
            Assertions.assertTrue(store.save(signed));
            Assertions.assertFalse(store.save(signed));
            Assertions.assertEquals(Receipt.STORED, index.accept(store.pending(0, "", 1).getFirst().bytes(), 0, NOW));
        }
        /* The real retry path must reproduce the exact bytes after the process restarts. */
        EmbeddedChannel hub = new EmbeddedChannel();
        try (ResultOutbox outbox = new ResultOutbox(key, new RankingStore(file))) {
            outbox.connect(0, hub);
            outbox.receipt(0, hub, Receipt.DUPLICATE.ordinal(), HexFormat.of().parseHex(signed.signature()));
        }
        OutgoingPacket sent = hub.readOutbound();
        Assertions.assertNotNull(sent);
        Assertions.assertEquals(Packets.RESULTS.ordinal(), sent.toByteArray()[0]);
        Assertions.assertEquals(Receipt.DUPLICATE, index.accept(Arrays.copyOfRange(sent.toByteArray(), 2, sent.size()), 0, NOW));
        hub.finishAndReleaseAll();
        try (RankingStore store = new RankingStore(file)) {
            Assertions.assertEquals(index.rank(10), store.rank(10));
            Assertions.assertTrue(store.pending(0, "", 10).isEmpty());
            Assertions.assertEquals(List.of(signed), store.pending(10, "", 10));
            store.acknowledge(10, signed.signature());
            Assertions.assertEquals(List.of(signed), store.pending(20, "", 10));
            Assertions.assertEquals(signed, store.result(signed.match().id()));
        }
    }
}
