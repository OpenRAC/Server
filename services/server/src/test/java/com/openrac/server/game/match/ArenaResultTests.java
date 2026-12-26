package com.openrac.server.game.match;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.model.results.Match;
import com.openrac.common.model.results.Score;
import com.openrac.common.model.results.SignedResult;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.utils.Clock;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.directory.NameLog;
import com.openrac.server.database.RankingStore;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.rac4.ArenaRoom;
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
import java.util.stream.IntStream;

/**
 * Follows matches of Deadlocked from the settings to the signed result, in the disc's rooms and in
 * rooms of 24.
 */

@DisplayName("Arena Result")
class ArenaResultTests {
    private static final int MAP = 41;
    private static final int CONQUEST = 0;
    private static final int CAPTURE_THE_FLAG = 1;
    private static final int DEATHMATCH = 2;
    private static final int KING_OF_THE_HILL = 3;
    private static final int PLAYED = 50_000; // Milliseconds: more than anybody holds the hill, less than clocks may differ.

    /**
     * @param count How many players.
     * @return As many logged in consoles that can report results.
     */

    private static List<Session> createPlayers(int count) {
        List<Session> players = new ArrayList<>();

        for (int i = 0; i < count; i++) {
            Session player = new Session(new EmbeddedChannel(), "player" + i, false, true, true);

            player.identify("player" + i, String.format("%064x", i + 1), "private", i + 1);
            player.getClient().setExtensions(CapabilityConstants.EXT_RESULTS);
            players.add(player);
        }

        return players;
    }

    /**
     * @param party The party.
     * @param packet A packet of the host, for everybody.
     */

    private static void broadcast(Party party, byte[] packet) {
        Assertions.assertTrue(party.getRelay().relay(party.getHost(), 0, new RelayFrame(party.getHost(), packet), packet));
    }

    /**
     * @param reason Why the match ended.
     * @param team The winning team.
     * @param player The winning slot.
     * @return The game's end of match packet. Its message starts at the fifth byte.
     */

    private static ByteBuffer createEnd(int reason, int team, int player) {
        return ArenaRoom.createPacket(5, 0x4E8).put(4, (byte) reason).put(4 + 0xC, (byte) 0x82).putInt(4 + 0x2C, team).putInt(4 + 0x30, player);
    }

    /**
     * @param match The match's id.
     * @param end The end the host reports.
     * @return Its report.
     */

    private static ByteBuffer createReport(UUID match, Observation end) {
        ByteBuffer report = ByteBuffer.allocate(50 + 10 * end.scores().size());

        report.putLong(match.getMostSignificantBits()).putLong(match.getLeastSignificantBits()).putInt(0).putInt(1);
        report.put((byte) end.scores().size()).put((byte) end.reason()).putInt(end.objective());

        for (int score : end.teams()) report.putShort((short) score);
        for (Score score : end.scores()) score.write(report, OnlineGame.DEADLOCKED);

        return report.flip();
    }

    /**
     * Builds a report's scores.
     * @param width How many columns it has.
     * @param slot The slot with a score.
     * @param score Its score. The others have none.
     * @return Every column.
     */

    private static List<Score> createScores(int width, int slot, Score score) {
        List<Score> scores = new ArrayList<>();

        for (int i = 0; i < width; i++) scores.add(i == slot ? score : Score.ZERO);

        return scores;
    }

    /**
     * Plays one match to its end and reads the result back.
     * @param folder Where the results go.
     * @param room The room, with its settings published.
     * @param scores The half with the players past ten, or null.
     * @param end The game's end packet.
     * @param report What the host reports.
     * @return The signed match, or null when the report was refused.
     */

    private static Match play(Path folder, ArenaRoom room, byte[] scores, ByteBuffer end, Observation report) throws Exception {
        TestKeys key = TestKeys.create();
        Path file = folder.resolve("results.mv");
        Party party = room.getParty();
        UUID id;
        boolean accepted;

        try (NameLog names = new NameLog(key.publicKey(), Set.of(), null); ResultOutbox outbox = ResultOutbox.open(key, file, names)) {
            Assertions.assertNotNull(outbox);
            party.setState(MatchState.STARTED, false);
            id = party.getMatch().getTracker().getId();

            for (Session member : party.getMembers()) party.getMatch().ready(member, Clock.now());

            // A wide party's other players go first.
            if (scores != null) broadcast(party, scores);

            broadcast(party, end.array());
            accepted = party.getMatch().observe(party.getHost(), true, createReport(id, report), Clock.now() + PLAYED);
            party.setState(MatchState.STAGING, false);
        }

        try (RankingStore store = new RankingStore(file)) {
            SignedResult result = store.getResult(id);

            Assertions.assertEquals(accepted, result != null);

            // The refused ones leave no trace.
            if (result == null) return null;

            Assertions.assertTrue(result.isVerified());

            return result.match();
        }
    }

    /**
     * Plays capture the flag between two until the time is up. The first one captures once.
     * @param folder Where the result goes.
     * @param named The team the broadcast names, or -1.
     * @param totals The teams' captures in the report.
     * @return The signed match, or null when it was refused.
     */

    private static Match capture(Path folder, int named, List<Integer> totals) throws Exception {
        try (ArenaRoom room = new ArenaRoom(10, createPlayers(2))) {
            room.seat(MAP, CAPTURE_THE_FLAG);

            ByteBuffer end = createEnd(1, named, -1).put(4 + 0x448, (byte) 1);

            return play(folder, room, null, end, new Observation(1, named, totals, createScores(10, 0, new Score(0, 0, 0, 1, 0, 0))));
        }
    }

    @Nested
    @DisplayName("Ending Tests")
    class EndingTests {
        @Test
        @DisplayName("A deathmatch of ten ends at the frag limit")
        void testDeathmatch(@TempDir Path folder) throws Exception {
            try (ArenaRoom room = new ArenaRoom(10, createPlayers(3))) {
                broadcast(room.getParty(), ArenaRoom.createRules(false, 5));
                room.seat(MAP, DEATHMATCH);

                ByteBuffer end = createEnd(2, -1, 1).putShort(4 + 0x3A8 + 2, (short) 5).putShort(4 + 0x3BC + 2, (short) 1);
                Observation report = new Observation(2, 1, List.of(0, 0, 0, 0, 0, 0, 0, 0, 0, 0), createScores(10, 1, new Score(5, 1, 0, 0, 0, 0)));
                Match match = play(folder, room, null, end, report);

                Assertions.assertEquals(OnlineGame.DEADLOCKED, match.game());
                Assertions.assertTrue(match.individual());
                Assertions.assertEquals(1, match.winner());
                Assertions.assertEquals(5, match.limit());
                Assertions.assertEquals(5, match.roster().get(1).score().kills());
            }
        }

        @Test
        @DisplayName("Conquest between 24 players keeps the columns past ten")
        void testConquestOfTwentyFour(@TempDir Path folder) throws Exception {
            try (ArenaRoom room = new ArenaRoom(24, createPlayers(24))) {
                room.seat(MAP, CONQUEST);

                ByteBuffer scores = ByteBuffer.allocate(2 + 120 * 14).order(ByteOrder.LITTLE_ENDIAN).put(0, (byte) 5).put(1, (byte) 24);

                // The last slot: kills, deaths, a node taken and its points.
                scores.putShort(2 + 88 * 14 + 26, (short) 7).putShort(2 + 90 * 14 + 26, (short) 2).put(2 + 104 * 14 + 13, (byte) 3)
                        .putShort(2 + 118 * 14 + 26, (short) 250);

                ByteBuffer end = createEnd(1, 1, -1).putShort(4 + 0xE, (short) 90).putShort(4 + 0x10, (short) 250);
                Observation report = new Observation(1, 1, List.of(90, 250, 0, 0, 0, 0, 0, 0, 0, 0), createScores(24, 23, new Score(7, 2, 0, 3, 0, 250)));
                Match match = play(folder, room, scores.array(), end, report);

                Assertions.assertEquals(1, match.winner());
                Assertions.assertEquals(24, match.roster().size());
                Assertions.assertEquals(new Score(7, 2, 0, 3, 0, 250), match.roster().getLast().score());
            }
        }

        @Test
        @DisplayName("Twelve who play alone have twelve teams, and the last of them can win")
        void testAloneInLargeRoom(@TempDir Path folder) throws Exception {
            try (ArenaRoom room = new ArenaRoom(24, createPlayers(12))) {
                byte[] wide = ArenaRoom.createWideSettings(IntStream.range(0, 12).toArray());
                byte[] settings = ArenaRoom.createSettings(MAP, DEATHMATCH, IntStream.range(0, 10).toArray());

                // Teams keep their numbers when players move to other slots.
                for (int i = 0; i < 10; i++) settings[17 + 0xFA + i] = (byte) (11 - i);

                wide[5 + 25 * 14] = 1;
                wide[5 + 25 * 14 + 1] = 0;
                broadcast(room.getParty(), ArenaRoom.createRules(false, 5));
                broadcast(room.getParty(), wide);
                broadcast(room.getParty(), settings);

                // Player eleven has the second row of fourteen.
                ByteBuffer scores = ByteBuffer.allocate(2 + 120 * 14).order(ByteOrder.LITTLE_ENDIAN).put(0, (byte) 5).put(1, (byte) 24);

                scores.putShort(2 + 88 * 14 + 2, (short) 5);

                Match match = play(folder, room, scores.array(), createEnd(2, 11, 11), new Observation(2, 11, Collections.nCopies(10, 0), createScores(24, 11, new Score(5, 0, 0, 0, 0, 0))));

                Assertions.assertNotNull(match);
                Assertions.assertEquals(12, match.roster().size());
                Assertions.assertEquals(11, match.winner());
            }
        }

        @Test
        @DisplayName("The hill counts whole seconds and names its best team at the end of the time")
        void testKingOfTheHill(@TempDir Path folder) throws Exception {
            try (ArenaRoom room = new ArenaRoom(10, createPlayers(4))) {
                broadcast(room.getParty(), ArenaRoom.createRules(true, 0));
                room.seat(MAP, KING_OF_THE_HILL);

                ByteBuffer end = createEnd(1, -1, -1).putFloat(4 + 0x45C + 4 * 3, 41.9f);
                Observation report = new Observation(1, -1, List.of(0, 41, 0, 0, 0, 0, 0, 0, 0, 0), createScores(10, 3, new Score(0, 0, 0, 0, 0, 41)));

                Assertions.assertEquals(1, play(folder, room, null, end, report).winner());
            }
        }

        @Test
        @DisplayName("The captures of the final are those of the teams' players")
        void testCaptures(@TempDir Path folder) throws Exception {
            List<Integer> own = List.of(1, 0, 0, 0, 0, 0, 0, 0, 0, 0);
            List<Integer> others = List.of(0, 3, 0, 0, 0, 0, 0, 0, 0, 0);

            Assertions.assertEquals(0, capture(folder.resolve("own"), -1, own).winner());
            Assertions.assertEquals(0, capture(folder.resolve("named"), 0, own).winner());

            // Totals of nobody, and a broadcast that names the other team.
            Assertions.assertNull(capture(folder.resolve("others"), 0, others));
            Assertions.assertNull(capture(folder.resolve("wrong"), 1, own));
        }
    }

    @Nested
    @DisplayName("Agreement Tests")
    class AgreementTests {
        @Test
        @DisplayName("A report that differs from the broadcast is refused")
        void testConflict(@TempDir Path folder) throws Exception {
            try (ArenaRoom room = new ArenaRoom(10, createPlayers(2))) {
                broadcast(room.getParty(), ArenaRoom.createRules(false, 5));
                room.seat(MAP, DEATHMATCH);

                ByteBuffer end = createEnd(2, -1, 0).putShort(4 + 0x3A8, (short) 5);
                Observation report = new Observation(2, 1, List.of(0, 0, 0, 0, 0, 0, 0, 0, 0, 0), createScores(10, 1, new Score(5, 0, 0, 0, 0, 0)));

                Assertions.assertNull(play(folder, room, null, end, report));
            }
        }

        @Test
        @DisplayName("Old numbers of free slots and counts below zero change nothing")
        void testFreeSlots(@TempDir Path folder) throws Exception {
            try (ArenaRoom room = new ArenaRoom(24, createPlayers(2))) {
                room.seat(MAP, DEATHMATCH);

                ByteBuffer scores = ByteBuffer.allocate(2 + 120 * 14).order(ByteOrder.LITTLE_ENDIAN).put(0, (byte) 5).put(1, (byte) 24);

                // The last slot's kills, slot nine's and the first player's suicides.
                scores.putShort(2 + 88 * 14 + 26, (short) 4);

                ByteBuffer end = createEnd(1, -1, -1).putShort(4 + 0x3A8 + 18, (short) 1).putShort(4 + 0x3A8, (short) 2).putShort(4 + 0x3D0, (short) -1);
                Observation report = new Observation(1, -1, Collections.nCopies(10, 0), createScores(24, 0, new Score(2, 0, 0, 0, 0, 0)));

                Assertions.assertEquals(0, play(folder, room, scores.array(), end, report).winner());
            }
        }
    }
}
