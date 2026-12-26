package com.openrac.server.game.match;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.common.model.results.HostElection;
import com.openrac.common.model.results.Match;
import com.openrac.common.model.results.MatchRules;
import com.openrac.common.model.results.Score;
import com.openrac.common.model.results.SignedResult;
import com.openrac.common.net.packets.values.Participation;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.ranking.Rankings;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.directory.NameLog;
import com.openrac.server.database.RankingStore;
import com.openrac.server.game.integrity.IntegrityRound;
import com.openrac.server.game.maps.MapFiles;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.relay.RelayFrame;
import com.openrac.server.game.session.Session;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Checks signed attendance and score reconciliation across host changes. */

@DisplayName("Match Tracker")
class MatchTrackerTests {
    private final Session host = member("HostElection", 1), next = member("Next", 2), third = member("Third", 3);
    private final Party party = new Party("ROOM", host, "", SignedResult.FAMILY, 8);
    private final List<Match> saved = new ArrayList<>();
    private MatchTracker tracker;
    private TestKeys key;

    private Session member(String name, int id) {
        Session player = new Session(new EmbeddedChannel(), name, false, true, true);
        player.identify(name, Integer.toString(id).repeat(64), "private", id);
        player.getClient().setExtensions(CapabilityConstants.EXT_RESULTS);
        return player;
    }

    @BeforeEach
    void start() throws Exception {
        key = TestKeys.create();
        for (Session member : List.of(next, third)) {
            party.add(member);
            party.admit(member);
        }
        ByteBuffer settings = ByteBuffer.allocate(441);
        settings.put((byte) 2).putInt(1).putInt(1).putInt(-1).putInt(0);
        settings.putInt(437, 1).order(ByteOrder.LITTLE_ENDIAN);
        settings.putShort(397, (short) 41).putInt(401, 2);
        for (int i = 0; i < 8; i++) settings.putShort(241 + i * 2, (short) (i < 3 ? i : -1));
        Assertions.assertTrue(party.getRelay().relay(host, 0, new RelayFrame(host, settings.array()), settings.array()));
        tracker = new MatchTracker(party, 0, new MatchSettings(41, 2, 0, 0, true), key.publicKey(), 0, saved::add);
        for (Session member : party.getMembers()) tracker.startPlaying(member, 1000);
    }

    @AfterEach
    void cleanup() {
        for (Session member : List.of(host, next, third)) ((EmbeddedChannel) member.getChannel()).finishAndReleaseAll();
    }

    private Observation scores(int reason, int a, int b, int c) {
        List<Score> scores = new ArrayList<>(Collections.nCopies(8, Score.ZERO));
        int slot = 0;
        for (int kills : new int[]{a, b, c}) scores.set(slot++, new Score(kills, 1, 0, 0, 0, 0));
        return new Observation(reason, -1, 0, 0, scores);
    }

    private ByteBuffer report(UUID id, int epoch, int sequence, Observation obs) {
        ByteBuffer bytes = ByteBuffer.allocate(34 + 9 * obs.scores().size());
        bytes.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).putInt(epoch).putInt(sequence);
        bytes.put((byte) obs.scores().size()).put((byte) obs.reason()).putInt(obs.objective()).putShort((short) obs.blue()).putShort((short) obs.red());
        for (Score score : obs.scores()) score.write(bytes);
        return bytes.flip();
    }

    @Test
    @DisplayName("Takeover keeps starting slots and rejects stale frames")
    void testTakeoverKeepsStartingSlotsAndRejectsStaleFrames() {
        UUID id = tracker.getId();
        Observation checkpoint = scores(0, 3, 2, 0);
        Assertions.assertTrue(tracker.observe(host, false, report(id, 0, 1, checkpoint), 20_000));
        Assertions.assertFalse(tracker.observe(host, false, report(id, 0, 1, checkpoint), 21_000));
        Assertions.assertFalse(tracker.observe(host, false, report(UUID.randomUUID(), 0, 2, checkpoint), 21_000));
        Assertions.assertFalse(tracker.observe(host, false, report(id, 0, 2, scores(0, 0, 0, 0)), 21_000));
        tracker.leave(host, Participation.LEFT, 25_000);
        party.remove(host, Participation.LEFT);
        tracker.elect(next, 1, 25_000);
        tracker.leave(third, Participation.AWAY, 26_000);
        tracker.resume(third, 31_000);
        Assertions.assertFalse(tracker.observe(host, false, report(id, 1, 1, checkpoint), 32_000));
        Assertions.assertFalse(tracker.observe(next, false, report(id, 0, 1, checkpoint), 32_000));
        Observation end = scores(1, 99, 7, 2);
        tracker.corroborate(end);
        Assertions.assertTrue(tracker.observe(next, true, report(id, 1, 1, end), 48_000));
        Assertions.assertFalse(tracker.observe(next, true, report(id, 1, 2, end), 49_000));
        tracker.finishEarly(50_000);
        Assertions.assertEquals(1, saved.size());
        Match match = saved.getFirst();
        Assertions.assertEquals(List.of(new HostElection(0, 0), new HostElection(1, 1)), match.hosts());
        Assertions.assertEquals(3, match.roster().getFirst().score().kills());
        Assertions.assertEquals(24_000, match.roster().getFirst().played());
        Assertions.assertEquals(42_000, match.roster().getLast().played());
        Assertions.assertEquals(1, match.winner());
        Assertions.assertEquals(1, Rankings.rebuild(saved).getRank(2).wins());
    }

    @Test
    @DisplayName("Departure costs only the voluntary host")
    void testDepartureCostsOnlyTheVoluntaryHost() {
        Observation first = scores(1, 6, 2, 0);
        tracker.corroborate(first);
        Assertions.assertTrue(tracker.observe(host, true, report(tracker.getId(), 0, 1, first), 60_000));
        MatchTracker rematch = new MatchTracker(party, 0, new MatchSettings(41, 2, 0, 0, true), key.publicKey(), 0, saved::add);
        for (Session member : party.getMembers()) rematch.startPlaying(member, 0);
        Assertions.assertTrue(rematch.observe(host, false, report(rematch.getId(), 0, 1, scores(0, 2, 1, 0)), 20_000));
        rematch.leave(next, Participation.KICKED, 25_000);
        rematch.leave(third, Participation.AWAY, 26_000);
        rematch.leave(host, Participation.LEFT, 30_000);
        rematch.finishEarly(70_000);
        Rankings rebuilt = Rankings.rebuild(saved);
        Assertions.assertEquals(90, rebuilt.getRank(1).points());
        Assertions.assertEquals(10, rebuilt.getRank(2).points());
        Assertions.assertEquals(10, rebuilt.getRank(3).points());
        Assertions.assertEquals(1, rebuilt.getRank(1).games());
        Assertions.assertEquals(1, rebuilt.getRank(1).partials());
    }

    @Test
    @DisplayName("Kick and conflicting final keep only the checkpoint")
    void testKickAndConflictingFinalKeepOnlyTheCheckpoint() {
        Assertions.assertTrue(tracker.observe(host, false, report(tracker.getId(), 0, 1, scores(0, 1, 2, 3)), 20_000));
        tracker.leave(third, Participation.KICKED, 21_000);
        tracker.corroborate(scores(1, 6, 2, 0));
        Assertions.assertFalse(tracker.observe(host, true, report(tracker.getId(), 0, 2, scores(1, 7, 2, 0)), 40_000));
        tracker.finishEarly(42_000);
        Match partial = saved.getFirst();
        Assertions.assertFalse(partial.isComplete());
        Assertions.assertEquals(-1, partial.winner());
        Assertions.assertEquals(1, partial.roster().getFirst().score().kills());
        Assertions.assertEquals(3, partial.roster().getLast().score().kills());
        Assertions.assertEquals(Participation.KICKED, partial.roster().getLast().state());
        Rankings ranks = Rankings.rebuild(saved);
        Assertions.assertEquals(1, ranks.getRank(3).partials());
        Assertions.assertEquals(0, ranks.getRank(1).points());
    }

    @Test
    @DisplayName("A kick in the final minute forfeits the host even before the first checkpoint")
    void testHostForfeit() {
        tracker.noteHostAction(host, 21_000);
        tracker.leave(third, Participation.KICKED, 21_000);
        tracker.finishEarly(42_000);
        Match partial = saved.getFirst();
        Assertions.assertFalse(partial.isComplete());
        Assertions.assertEquals(Participation.LEFT, partial.roster().getFirst().state());
        Assertions.assertEquals(Participation.KICKED, partial.roster().getLast().state());
        Assertions.assertTrue(partial.isPlausible(System.currentTimeMillis() + 42_000));
    }

    @Test
    @DisplayName("No final or checkpoint cannot invent aResult")
    void testNoFinalOrCheckpointCannotInventAResult() {
        tracker.finishEarly(45_000);
        Assertions.assertTrue(saved.isEmpty());
    }

    @Test
    @DisplayName("Full relay and observation publish one signed match")
    void testFullRelayAndObservationPublishOneSignedMatch(@TempDir Path folder) {
        Path file = folder.resolve("test.mv");
        UUID id;
        try (NameLog names = new NameLog(key.publicKey(), Set.of(), null);
             ResultOutbox service = ResultOutbox.open(key, file, names)) {
            party.setState(MatchState.STARTED, false);
            id = party.getMatch().getTracker().getId();
            party.setState(MatchState.STARTED, false);
            Assertions.assertEquals(id, party.getMatch().getTracker().getId());
            ByteBuffer frame = ByteBuffer.allocate(108).order(ByteOrder.LITTLE_ENDIAN);
            frame.put((byte) 10).put((byte) 0xC0).put((byte) 2).put((byte) 5).put((byte) 1);
            frame.put(16, (byte) 0x82).putInt(32, -1);
            for (int i = 0; i < 3; i++) frame.putShort(36 + 4 * i, (short) i).putShort(38 + 4 * i, (short) 1);
            Assertions.assertTrue(party.getRelay().relay(host, 0, new RelayFrame(host, frame.array()), frame.array()));
            Assertions.assertNull(party.getMatch().getIntegrity());
            // Exercise the independent FINAL retirement path.
            party.getMatch().setIntegrity(new IntegrityRound());
            Assertions.assertTrue(party.getMatch().observe(host, true, report(id, 0, 1, scores(1, 0, 1, 2)), com.openrac.common.utils.Clock.now() + 1000));
            Assertions.assertNull(party.getMatch().getIntegrity());
            party.setState(MatchState.STAGING, false);
        }
        try (RankingStore store = new RankingStore(file)) {
            Assertions.assertTrue(store.getResult(id).isVerified());
            Assertions.assertEquals(2, store.getResult(id).match().winner());
            Assertions.assertEquals(1, store.getWaiting(0, null, "", 10).size());
        }
    }

    @Test
    @DisplayName("A match on a custom map is not ranked")
    void testCustomMap(@TempDir Path folder) {
        try (NameLog names = new NameLog(key.publicKey(), Set.of(), null);
             ResultOutbox service = ResultOutbox.open(key, folder.resolve("test.mv"), names)) {
            Assertions.assertNotNull(service);
            party.getSettings().getMap().setMap(MapFiles.createMap(1, 41, "Docks", 16));
            party.setState(MatchState.STARTED, false);
            Assertions.assertNull(party.getMatch().getTracker());
            party.setState(MatchState.STAGING, false);
        }
    }

    @Test
    @DisplayName("Channel five wide columns and capture winner")
    void testChannelFiveWideColumnsAndCaptureWinner() {
        ByteBuffer frame = ByteBuffer.allocate(106).order(ByteOrder.LITTLE_ENDIAN);
        frame.put(2, (byte) 5).putShort(16, (short) 3).putShort(18, (short) 4).putShort(34, (short) 0x123);
        ByteBuffer wide = ByteBuffer.allocate(145).order(ByteOrder.LITTLE_ENDIAN);
        wide.put(0, (byte) 24).putShort(61, (short) 42).putShort(63, (short) 9).putShort(95, (short) 2);
        wide.put(112, (byte) 3).put(128, (byte) 4).put(144, (byte) 5);
        Observation end = Observation.readBroadcast(frame, wide);
        Assertions.assertEquals(0x123, end.scores().getFirst().kills());
        Assertions.assertEquals(new Score(42, 9, 2, 3, 4, 5), end.scores().getLast());
        Assertions.assertEquals(1, MatchRules.decideWinner(1, end.reason(), end.blue(), end.red(), -1, List.of()));
        Assertions.assertEquals(-1, MatchRules.decideWinner(0, 1, 0, 1, 0, List.of()));
        Assertions.assertEquals(0, MatchRules.decideWinner(0, 3, 0, 1, 0, List.of()));
    }
}
