package com.openrac.hub.ranking;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.SignedResults;
import com.openrac.common.database.accounts.AccountRow;
import com.openrac.common.database.results.MemoryResultIndexDao;
import com.openrac.common.database.stats.LadderRow;
import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.model.results.HostElection;
import com.openrac.common.model.results.Match;
import com.openrac.common.model.results.RosterEntry;
import com.openrac.common.model.results.Score;
import com.openrac.common.model.results.Seat;
import com.openrac.common.model.results.SignedResult;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.values.Participation;
import com.openrac.common.net.packets.values.Receipt;
import com.openrac.common.ranking.Rank;
import com.openrac.common.ranking.RankingSource;
import com.openrac.common.system.constants.ResultConstants;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.controllers.StatsController;
import com.openrac.hub.worker.BackgroundWorker;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * Which signed results the hub takes, and the ladder they add up to.
 */

@DisplayName("Result index")
class ResultIndexTests {
    private ServerKey key;
    private ResultIndex index;

    @BeforeEach
    void before() throws Exception {
        key = TestKeys.create();
        index = new ResultIndex(new MemoryResultIndexDao(), new TrustPolicy(key.publicKey()), Profiles::find);
    }

    @Test
    @DisplayName("Resubmission and conflicting uploads")
    void testResubmissionAndConflictingUploads() {
        UUID id = UUID.randomUUID();
        SignedResult signed = SignedResults.create(key, id, SignedResults.NOW, 8, 1);
        byte[] bytes = signed.serialize();
        Assertions.assertEquals(signed, SignedResult.read(bytes));
        Assertions.assertEquals(Receipt.REJECTED, index.accept(bytes, 99, SignedResults.NOW));
        Assertions.assertEquals(Receipt.STORED, index.accept(bytes, 10, SignedResults.NOW));
        Assertions.assertEquals(Receipt.DUPLICATE, index.accept(bytes, 0, SignedResults.NOW));
        Assertions.assertEquals(Receipt.DUPLICATE, index.accept(bytes, 20, SignedResults.NOW));
        Assertions.assertEquals(Receipt.CONFLICT, index.accept(SignedResults.create(key, id, SignedResults.NOW, 9, 1).serialize(), 0, SignedResults.NOW));
        Assertions.assertNull(index.getRanking(OnlineGame.UP_YOUR_ARSENAL).getRank(0));
        Assertions.assertEquals(1, index.getRanking(OnlineGame.UP_YOUR_ARSENAL).getRank(10).wins());
        Assertions.assertEquals(100, index.getRanking(OnlineGame.UP_YOUR_ARSENAL).getRank(10).points());
        Assertions.assertEquals(8, index.getRanking(OnlineGame.UP_YOUR_ARSENAL).getRank(20).deaths());
        Assertions.assertEquals(2, index.getRanking(OnlineGame.UP_YOUR_ARSENAL).getPosition(20, 0, true).position());
        LadderRow row = index.getRanking(OnlineGame.UP_YOUR_ARSENAL).getPage(0, true, 1, 1).rows().getFirst();
        Assertions.assertEquals("Ratchet", row.name());
        Assertions.assertEquals(100, row.stats().length);
        Assertions.assertEquals(8, row.stats()[3]);
        Assertions.assertEquals(1, index.getResults().findAll().size());
    }

    @Test
    @DisplayName("Each game has a ladder of its own, which a late match rebuilds")
    void testLadderOfEachGame() {
        long end = SignedResults.NOW;

        Assertions.assertEquals(Receipt.STORED, index.accept(SignedResults.create(key, UUID.randomUUID(), end, 8, 1).serialize(), 0, end));
        Assertions.assertEquals(Receipt.STORED, index.accept(SignedResults.createArena(key, UUID.randomUUID(), end, 6).serialize(), 0, end));
        Assertions.assertEquals(Receipt.STORED, index.accept(SignedResults.createArena(key, UUID.randomUUID(), end - 120_000, 4).serialize(), 0, end));

        RankingSource arsenal = index.getRanking(OnlineGame.UP_YOUR_ARSENAL);
        RankingSource deadlocked = index.getRanking(OnlineGame.DEADLOCKED);

        Assertions.assertEquals(8, arsenal.getRank(10).kills());
        Assertions.assertEquals(0, arsenal.getRank(20).wins());
        Assertions.assertEquals(2, deadlocked.getRank(20).games());
        Assertions.assertEquals(10, deadlocked.getRank(20).kills());
        Assertions.assertEquals(2, deadlocked.getPosition(10, 0, true).position());
        Assertions.assertEquals(2, index.getResults().findRanking(10, "rac4-60-1").position());
        Assertions.assertEquals(1, index.getResults().findRanking(10, SignedResult.FAMILY).position());
    }

    @Test
    @DisplayName("Verified medius reads ignore client written ladders")
    void testVerifiedMediusReadsIgnoreClientWrittenLadders() {
        BackgroundWorker.setExecutor(Runnable::run);
        EmbeddedChannel modern = new EmbeddedChannel(), legacy = new EmbeddedChannel();
        String family = SignedResult.FAMILY;
        Assertions.assertEquals(Receipt.STORED, index.accept(SignedResults.create(key, UUID.randomUUID(), SignedResults.NOW, 8, 1).serialize(), 0, SignedResults.NOW));
        StatsController.offerRanking(modern, index);
        OutgoingPacket announcement = modern.readOutbound();
        Assertions.assertArrayEquals(new byte[]{(byte) Packets.RESULTS.ordinal(), (byte) Opcodes.Results.INDEX.ordinal(), ResultConstants.RESULT_SCHEMA},
                announcement.toByteArray());
        StatsController.saveLadder(modern, new AccountRow(10, "Ratchet", ""), family, 0, new int[]{9999});
        answer(modern, Opcodes.Stats.LADDER_WRITE);
        for (EmbeddedChannel link : List.of(legacy, modern)) {
            StatsController.sendLadder(link, family, 10, 0);
            InputBuffer row = answer(link, Opcodes.Stats.LADDER_READ);
            Assertions.assertEquals(10, row.readLong());
            Assertions.assertEquals(0, row.readInt());
            Assertions.assertEquals(link == legacy ? 1 : 100, row.readUnsignedByte());
            Assertions.assertEquals(link == legacy ? 9999 : 100, row.readInt());
        }
        StatsController.sendPage(modern, family, 0, 0, true, 1, 1);
        InputBuffer page = answer(modern, Opcodes.Stats.LADDER_PAGE);
        Assertions.assertEquals(2, page.readInt());
        Assertions.assertEquals(1, page.readUnsignedByte());
        Assertions.assertEquals(1, page.readInt());
        Assertions.assertEquals(10, page.readLong());
        Assertions.assertEquals("Ratchet", page.readString());
        Assertions.assertEquals(100, page.readUnsignedByte());
        Assertions.assertEquals(100, page.readInt());
        StatsController.sendPosition(modern, family, 20, 0, 0, true);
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
        SignedResult valid = SignedResults.create(key, UUID.randomUUID(), SignedResults.NOW, 8, 1);
        byte[] bytes = valid.serialize();
        for (int n = 0; n < bytes.length; n++) Assertions.assertEquals(Receipt.REJECTED, index.accept(Arrays.copyOf(bytes, n), 0, SignedResults.NOW));
        Assertions.assertEquals(Receipt.REJECTED, index.accept(Arrays.copyOf(bytes, bytes.length + 1), 0, SignedResults.NOW));
        bytes[bytes.length - 1] ^= 1;
        Assertions.assertEquals(Receipt.REJECTED, index.accept(bytes, 0, SignedResults.NOW));
        Assertions.assertEquals(Receipt.REJECTED, index.accept(SignedResults.create(key, UUID.randomUUID(), SignedResults.NOW, 8, 23).serialize(), 0, SignedResults.NOW));
        Assertions.assertEquals(Receipt.REJECTED, index.accept(SignedResults.create(key, UUID.randomUUID(), SignedResults.NOW, 500, 1).serialize(), 0, SignedResults.NOW));
        Assertions.assertEquals(Receipt.REJECTED, index.accept(SignedResults.create(key, UUID.randomUUID(), SignedResults.NOW + 60_001, 8, 1).serialize(), 0, SignedResults.NOW));
        Assertions.assertEquals(Receipt.REJECTED, new ResultIndex(new MemoryResultIndexDao(), new TrustPolicy(key.publicKey()), ignored -> Profiles.find(SignedResults.FIRST_KEY)).accept(valid.serialize(), 0, SignedResults.NOW));
        Assertions.assertEquals(Receipt.UNTRUSTED, new ResultIndex(new MemoryResultIndexDao(), new TrustPolicy(""), Profiles::find).accept(valid.serialize(), 0, SignedResults.NOW));
        TrustPolicy history = new TrustPolicy(key.publicKey() + "@" + (SignedResults.NOW - 60_000) + "@" + (SignedResults.NOW + 1));
        ResultIndex rotated = new ResultIndex(new MemoryResultIndexDao(), history, Profiles::find);
        Assertions.assertEquals(Receipt.STORED, rotated.accept(valid.serialize(), 0, SignedResults.NOW));
        Assertions.assertEquals(Receipt.UNTRUSTED, rotated.accept(SignedResults.create(key, UUID.randomUUID(), SignedResults.NOW + 1, 8, 1).serialize(), 0, SignedResults.NOW));
        Assertions.assertEquals(Receipt.UNTRUSTED, rotated.accept(SignedResults.create(key, UUID.randomUUID(), SignedResults.NOW - 1, 8, 1).serialize(), 0, SignedResults.NOW));
        Assertions.assertTrue(index.getResults().findAll().isEmpty());
    }

    @Test
    @DisplayName("Mode specific targets and winner are required")
    void testModeSpecificTargetsAndWinnerAreRequired() {
        List<RosterEntry> seats = List.of(new RosterEntry(new Seat(1, 0, 0, 0, 10, SignedResults.FIRST_KEY), 45_000, Participation.PRESENT, new Score(6, 2, 1, 0, 0, 0)),
                new RosterEntry(new Seat(2, 1, 0, 1, 20, SignedResults.SECOND_KEY), 45_000, Participation.PRESENT, new Score(2, 6, 0, 0, 0, 0)));
        for (int mode = 0; mode < 3; mode++) {
            int reason = mode == 2 ? 2 : mode + 3;
            for (int winner : List.of(0, 1)) {
                Match match = new Match(UUID.randomUUID(), key.publicKey(), 42, mode, 0x12345678, false, mode == 0 ? 0 : 5,
                        SignedResults.NOW - 60_000, SignedResults.NOW, List.of(new HostElection(1, 0)), reason, mode == 1 ? 5 : 0, 0, winner, seats);
                Assertions.assertEquals(mode == 0 || winner == 0, match.isPlausible(SignedResults.NOW));
                SignedResult candidate = new SignedResult(match, key.sign(SignedResult.createBody(match)));
                Assertions.assertEquals(mode == 0 || winner == 0 ? Receipt.STORED : Receipt.REJECTED, index.accept(candidate.serialize(), 0, SignedResults.NOW));
            }
        }
    }

    @Test
    @DisplayName("Repeats late arrival rebuild and erasure")
    void testRepeatsLateArrivalRebuildAndErasure() {
        SignedResult last = SignedResults.create(key, UUID.randomUUID(), SignedResults.NOW, 8, 1);
        Assertions.assertEquals(Receipt.STORED, index.accept(last.serialize(), 0, SignedResults.NOW));
        for (int offset = 1; offset <= 2; offset++)
            Assertions.assertEquals(Receipt.STORED, index.accept(SignedResults.create(key, UUID.randomUUID(), SignedResults.NOW - 60_000 * offset, 8, 1).serialize(), 0, SignedResults.NOW));
        Rank rank = index.getRanking(OnlineGame.UP_YOUR_ARSENAL).getRank(10);
        Assertions.assertEquals(150, rank.points());
        Assertions.assertEquals(2, rank.wins());
        index.rebuild();
        Assertions.assertEquals(rank, index.getRanking(OnlineGame.UP_YOUR_ARSENAL).getRank(10));
        index.deleteAccount(20);
        Assertions.assertTrue(index.getResults().findAll().isEmpty());
        Assertions.assertNull(index.getRanking(OnlineGame.UP_YOUR_ARSENAL).getRank(10));
        Assertions.assertEquals(Receipt.DELETED, index.accept(last.serialize(), 10, SignedResults.NOW));
        Assertions.assertEquals(Receipt.DELETED, index.accept(SignedResults.create(key, UUID.randomUUID(), SignedResults.NOW, 8, 1).serialize(), 0, SignedResults.NOW));
    }

    private InputBuffer answer(EmbeddedChannel link, Opcodes.Stats op) {
        OutgoingPacket reply = link.readOutbound();
        InputBuffer payload = new InputBuffer(reply.toByteArray());
        Assertions.assertEquals(Packets.STATS.ordinal(), payload.readUnsignedByte());
        Assertions.assertEquals(op.ordinal(), payload.readUnsignedByte());
        return payload;
    }
}
