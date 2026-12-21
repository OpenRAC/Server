package com.openrac.server.results;

import com.openrac.TestKeys;
import com.openrac.hub.Background;
import com.openrac.hub.accounts.Account;
import com.openrac.hub.accounts.identity.Profile;
import com.openrac.hub.accounts.identity.RecoveryWait;
import com.openrac.hub.indexer.Ingest;
import com.openrac.hub.indexer.Rankings;
import com.openrac.hub.indexer.TrustPolicy;
import com.openrac.hub.stats.StatsController;
import com.openrac.identity.ServerKey;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.Opcodes.Participation;
import com.openrac.net.packets.Opcodes.Receipt;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.results.SignedResult;
import com.openrac.results.SignedResult.Host;
import com.openrac.results.SignedResult.Match;
import com.openrac.results.SignedResult.Row;
import com.openrac.results.SignedResult.Score;
import com.openrac.results.SignedResult.Seat;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Tests real Ed25519 envelopes, projection and crash recovery with no running service. */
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
    void resubmissionAndConflictingUploads() {
        UUID id = UUID.randomUUID();
        SignedResult signed = result(id, NOW, 8, 1);
        byte[] bytes = signed.bytes();
        assertEquals(signed, SignedResult.read(bytes));
        assertEquals(Receipt.REJECTED, index.accept(bytes, 99, NOW));
        assertEquals(Receipt.STORED, index.accept(bytes, 10, NOW));
        assertEquals(Receipt.DUPLICATE, index.accept(bytes, 0, NOW));
        assertEquals(Receipt.DUPLICATE, index.accept(bytes, 20, NOW));
        assertEquals(Receipt.CONFLICT, index.accept(result(id, NOW, 9, 1).bytes(), 0, NOW));
        assertNull(index.rank(0));
        assertEquals(1, index.rank(10).wins());
        assertEquals(100, index.rank(10).points());
        assertEquals(8, index.rank(20).deaths());
        assertEquals(2, index.position(20, 0, true).position());
        var row = index.page(0, true, 1, 1).rows().getFirst();
        assertEquals("Ratchet", row.name());
        assertEquals(100, row.stats().length);
        assertEquals(8, row.stats()[3]);
        assertEquals(1, index.results().size());
    }

    private InputBuffer answer(EmbeddedChannel link, Opcodes.Stats op) {
        OutgoingPacket reply = link.readOutbound();
        InputBuffer payload = new InputBuffer(reply.toByteArray());
        assertEquals(Packets.STATS.ordinal(), payload.readUnsignedByte());
        assertEquals(op.ordinal(), payload.readUnsignedByte());
        return payload;
    }

    @Test
    void verifiedMediusReadsIgnoreClientWrittenLadders() {
        Background.setExecutor(Runnable::run);
        EmbeddedChannel modern = new EmbeddedChannel(), legacy = new EmbeddedChannel();
        String family = SignedResult.FAMILY;
        assertEquals(Receipt.STORED, index.accept(result(UUID.randomUUID(), NOW, 8, 1).bytes(), 0, NOW));
        StatsController.verified(modern, index);
        OutgoingPacket announcement = modern.readOutbound();
        assertArrayEquals(new byte[]{(byte) Packets.RESULTS.ordinal(), (byte) Opcodes.Results.INDEX.ordinal(), Opcodes.RESULT_SCHEMA},
                announcement.toByteArray());
        StatsController.writeLadder(modern, new Account(10, "Ratchet", ""), family, 0, new int[]{9999});
        answer(modern, Opcodes.Stats.LADDER_WRITE);
        for (EmbeddedChannel link : List.of(legacy, modern)) {
            StatsController.readLadder(link, family, 10, 0);
            InputBuffer row = answer(link, Opcodes.Stats.LADDER_READ);
            assertEquals(10, row.readLong());
            assertEquals(0, row.readInt());
            assertEquals(link == legacy ? 1 : 100, row.readUnsignedByte());
            assertEquals(link == legacy ? 9999 : 100, row.readInt());
        }
        StatsController.page(modern, family, 0, 0, true, 1, 1);
        InputBuffer page = answer(modern, Opcodes.Stats.LADDER_PAGE);
        assertEquals(2, page.readInt());
        assertEquals(1, page.readUnsignedByte());
        assertEquals(1, page.readInt());
        assertEquals(10, page.readLong());
        assertEquals("Ratchet", page.readString());
        assertEquals(100, page.readUnsignedByte());
        assertEquals(100, page.readInt());
        StatsController.position(modern, family, 20, 0, 0, true);
        InputBuffer position = answer(modern, Opcodes.Stats.LADDER_POSITION);
        assertEquals(20, position.readLong());
        assertEquals(2, position.readInt());
        assertEquals(2, position.readInt());
        modern.finishAndReleaseAll();
        legacy.finishAndReleaseAll();
    }

    @Test
    void forgeryBadShapeIdentityPlausibilityAndKeyHistory() {
        SignedResult valid = result(UUID.randomUUID(), NOW, 8, 1);
        byte[] bytes = valid.bytes();
        for (int n = 0; n < bytes.length; n++) assertEquals(Receipt.REJECTED, index.accept(Arrays.copyOf(bytes, n), 0, NOW));
        assertEquals(Receipt.REJECTED, index.accept(Arrays.copyOf(bytes, bytes.length + 1), 0, NOW));
        bytes[bytes.length - 1] ^= 1;
        assertEquals(Receipt.REJECTED, index.accept(bytes, 0, NOW));
        assertEquals(Receipt.REJECTED, index.accept(result(UUID.randomUUID(), NOW, 8, 23).bytes(), 0, NOW));
        assertEquals(Receipt.REJECTED, index.accept(result(UUID.randomUUID(), NOW, 500, 1).bytes(), 0, NOW));
        assertEquals(Receipt.REJECTED, index.accept(result(UUID.randomUUID(), NOW + 60_001, 8, 1).bytes(), 0, NOW));
        assertEquals(Receipt.REJECTED, new Ingest(null, new TrustPolicy(key.publicKey()), ignored -> profile(A)).accept(valid.bytes(), 0, NOW));
        assertEquals(Receipt.UNTRUSTED, new Ingest(null, new TrustPolicy(""), this::profile).accept(valid.bytes(), 0, NOW));
        TrustPolicy history = new TrustPolicy(key.publicKey() + "@" + (NOW - 60_000) + "@" + (NOW + 1));
        Ingest rotated = new Ingest(null, history, this::profile);
        assertEquals(Receipt.STORED, rotated.accept(valid.bytes(), 0, NOW));
        assertEquals(Receipt.UNTRUSTED, rotated.accept(result(UUID.randomUUID(), NOW + 1, 8, 1).bytes(), 0, NOW));
        assertEquals(Receipt.UNTRUSTED, rotated.accept(result(UUID.randomUUID(), NOW - 1, 8, 1).bytes(), 0, NOW));
        assertTrue(index.results().isEmpty());
    }

    @Test
    void modeSpecificTargetsAndWinnerAreRequired() {
        var seats = List.of(new Row(new Seat(1, 0, 0, 0, 10, A), 45_000, Participation.PRESENT, new Score(6, 2, 1, 0, 0, 0)),
                new Row(new Seat(2, 1, 0, 1, 20, B), 45_000, Participation.PRESENT, new Score(2, 6, 0, 0, 0, 0)));
        for (int mode = 0; mode < 3; mode++) {
            int reason = mode == 2 ? 2 : mode + 3;
            for (int winner : List.of(0, 1)) {
                Match match = new Match(UUID.randomUUID(), key.publicKey(), 42, mode, 0x12345678, false, mode == 0 ? 0 : 5,
                        NOW - 60_000, NOW, List.of(new Host(1, 0)), reason, mode == 1 ? 5 : 0, 0, winner, seats);
                assertEquals(mode == 0 || winner == 0, match.plausible(NOW));
                SignedResult candidate = new SignedResult(match, key.sign(match.body()));
                assertEquals(mode == 0 || winner == 0 ? Receipt.STORED : Receipt.REJECTED, index.accept(candidate.bytes(), 0, NOW));
            }
        }
    }

    @Test
    void repeatsLateArrivalRebuildAndErasure(@TempDir Path folder) {
        SignedResult last = result(UUID.randomUUID(), NOW, 8, 1);
        assertEquals(Receipt.STORED, index.accept(last.bytes(), 0, NOW));
        for (int offset = 1; offset <= 2; offset++) {
            assertEquals(Receipt.STORED, index.accept(result(UUID.randomUUID(), NOW - 60_000 * offset, 8, 1).bytes(), 0, NOW));
        }
        Rankings.Rank rank = index.rank(10);
        assertEquals(125, rank.points());
        index.rebuild();
        assertEquals(rank, index.rank(10));
        index.delete(20);
        assertTrue(index.results().isEmpty());
        assertNull(index.rank(10));
        assertEquals(Receipt.DELETED, index.accept(last.bytes(), 10, NOW));
        assertEquals(Receipt.DELETED, index.accept(result(UUID.randomUUID(), NOW, 8, 1).bytes(), 0, NOW));

        Path file = folder.resolve("results.mv");
        try (RankingStore store = new RankingStore(file)) {
            assertTrue(store.save(last));
            store.delete(20);
        }
        try (RankingStore store = new RankingStore(file)) {
            assertNull(store.result(last.match().id()));
            assertNull(store.rank(10));
            assertFalse(store.save(last));
            assertTrue(store.pending(0, "", 10).isEmpty());
        }
    }

    @Test
    void restartBetweenHubCommitAndReceipt(@TempDir Path folder) {
        Path file = folder.resolve("results.mv");
        SignedResult signed = result(UUID.randomUUID(), NOW, 8, 1);
        try (RankingStore store = new RankingStore(file)) {
            assertTrue(store.save(signed));
            assertFalse(store.save(signed));
            assertEquals(Receipt.STORED, index.accept(store.pending(0, "", 1).getFirst().bytes(), 0, NOW));
        }
        // The real retry path must reproduce the exact bytes after the process restarts.
        EmbeddedChannel hub = new EmbeddedChannel();
        try (ResultOutbox outbox = new ResultOutbox(key, new RankingStore(file))) {
            outbox.connect(0, hub);
            outbox.receipt(0, hub, Receipt.DUPLICATE.ordinal(), HexFormat.of().parseHex(signed.signature()));
        }
        OutgoingPacket sent = hub.readOutbound();
        assertNotNull(sent);
        assertEquals(Packets.RESULTS.ordinal(), sent.toByteArray()[0]);
        assertEquals(Receipt.DUPLICATE, index.accept(Arrays.copyOfRange(sent.toByteArray(), 2, sent.size()), 0, NOW));
        hub.finishAndReleaseAll();
        try (RankingStore store = new RankingStore(file)) {
            assertEquals(index.rank(10), store.rank(10));
            assertTrue(store.pending(0, "", 10).isEmpty());
            assertEquals(List.of(signed), store.pending(10, "", 10));
            store.acknowledge(10, signed.signature());
            assertEquals(List.of(signed), store.pending(20, "", 10));
            assertEquals(signed, store.result(signed.match().id()));
        }
    }
}
