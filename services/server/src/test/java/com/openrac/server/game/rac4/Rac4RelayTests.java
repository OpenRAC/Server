package com.openrac.server.game.rac4;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.server.game.party.Party;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.stream.IntStream;

/**
 * Judges the sends of rooms of Deadlocked: who may publish the settings, what a seat may send and
 * the halves of a room of 24.
 */

@DisplayName("Rac4 Relay Tests")
class Rac4RelayTests {
    private static final int MAP = 41;
    private static final int DEATHMATCH = 2;
    private static final int CONQUEST = 0;

    @Nested
    @DisplayName("Settings Tests")
    class SettingsTests {

        @Test
        @DisplayName("Only the host seats the players, and only present ones")
        void testSeats() {
            try (ArenaRoom room = new ArenaRoom(10, 3)) {
                byte[] settings = ArenaRoom.createSettings(MAP, CONQUEST, 0, 1, 2);

                Assertions.assertFalse(room.send(1, -1, settings));
                Assertions.assertTrue(room.send(0, -1, settings));
                Assertions.assertEquals(MAP, room.getRelay().getMap());
                Assertions.assertEquals(new Party.Seat(room.getMember(1).getId(), 0, 1, 1), room.getRelay().getSeats().get(1));

                // One console has one player here, so it cannot fill two slots.
                Assertions.assertFalse(room.send(0, -1, ArenaRoom.createSettings(MAP, CONQUEST, 0, 1, 1)));
                Assertions.assertFalse(room.send(0, -1, ArenaRoom.createSettings(43, CONQUEST, 0, 1, 2)));
                Assertions.assertFalse(room.send(0, -1, ArenaRoom.createSettings(MAP, 5, 0, 1, 2)));
            }
        }

        @Test
        @DisplayName("A running match keeps its map, its mode and its seats")
        void testRunningMatch() {
            try (ArenaRoom room = new ArenaRoom(10, 3)) {
                room.seat(MAP, CONQUEST);
                room.getParty().setState(MatchState.STARTED, false);

                Assertions.assertFalse(room.send(0, -1, ArenaRoom.createSettings(42, CONQUEST, 0, 1, 2)));
                Assertions.assertFalse(room.send(0, -1, ArenaRoom.createSettings(MAP, DEATHMATCH, 0, 1, 2)));
                Assertions.assertFalse(room.send(0, -1, ArenaRoom.createSettings(MAP, CONQUEST, 0, 2, 1)));
                Assertions.assertTrue(room.send(0, -1, ArenaRoom.createSettings(MAP, CONQUEST, 0, 1, 2)));
            }
        }

        @Test
        @DisplayName("An elected host passes the settings on under the first host's number")
        void testElectedHost() {
            try (ArenaRoom room = new ArenaRoom(10, 3)) {
                room.seat(MAP, CONQUEST);
                room.getParty().changeHost(room.getMember(1));
                room.getRelay().elect();

                byte[] settings = ArenaRoom.createSettings(MAP, CONQUEST, 0, 1, 2);

                Assertions.assertFalse(room.send(1, -1, settings));

                // The owner is the sender, the creator stays.
                settings[12] = 1;
                Assertions.assertTrue(room.send(1, -1, settings));
                Assertions.assertFalse(room.send(0, -1, settings));
            }
        }

        @Test
        @DisplayName("The rules packet decides who plays alone")
        void testRules() {
            try (ArenaRoom room = new ArenaRoom(10, 3)) {
                room.seat(MAP, DEATHMATCH);
                Assertions.assertTrue(room.getRelay().isIndividual());
                Assertions.assertEquals(0, room.getRelay().getPingMap());
                Assertions.assertEquals(-1, room.getRelay().getTeam(room.getMember(1)));

                Assertions.assertFalse(room.send(1, -1, ArenaRoom.createRules(true, 15)));
                Assertions.assertTrue(room.send(0, -1, ArenaRoom.createRules(true, 15)));
                room.seat(MAP, DEATHMATCH);

                Assertions.assertFalse(room.getRelay().isIndividual());
                Assertions.assertEquals(15, room.getRelay().getLimit());
                Assertions.assertEquals(1, room.getRelay().getTeam(room.getMember(1)));
            }
        }

        @Test
        @DisplayName("A player object belongs to the console in its slot")
        void testPlayerObjects() {
            try (ArenaRoom room = new ArenaRoom(10, 3)) {
                room.seat(MAP, CONQUEST);

                ByteBuffer player = ByteBuffer.allocate(1 + 16 + 0xC0).put((byte) 2).putInt(2 << 16 | 5).putInt(0).putInt(1).putInt(1);

                player.put(17 + 0x54, (byte) 1);
                Assertions.assertFalse(room.send(2, -1, player.array()));
                Assertions.assertTrue(room.send(1, -1, player.array()));
                player.put(17 + 0x54, (byte) 2);
                Assertions.assertFalse(room.send(1, -1, player.array()));

                byte[] release = {3, 0, 2, 0, 5};

                Assertions.assertFalse(room.send(0, -1, release));
                Assertions.assertTrue(room.send(1, -1, release));
            }
        }
    }

    @Nested
    @DisplayName("Channel Tests")
    class ChannelTests {

        @Test
        @DisplayName("Nobody plays before the settings, or for somebody else")
        void testOwners() {
            try (ArenaRoom room = new ArenaRoom(10, 3)) {
                byte[] spawn = ArenaRoom.createPacket(10, 0x20).put(4, (byte) 1).array();
                byte[] shot = ArenaRoom.createPacket(14, 0x28).put(6, (byte) 1).putInt(12, 0x10000001).array();
                byte[] movement = ArenaRoom.createPacket(9, 0x20).array();

                Assertions.assertFalse(room.send(1, -1, spawn));
                room.seat(MAP, CONQUEST);

                for (byte[] packet : new byte[][]{spawn, shot}) {
                    Assertions.assertTrue(room.send(1, -1, packet));
                    Assertions.assertFalse(room.send(2, -1, packet));
                }

                Assertions.assertTrue(room.send(1, -1, movement));

                // The bit names a second player, whom this console does not have.
                movement[4 + 0x17] = 2;
                Assertions.assertFalse(room.send(1, -1, movement));
            }
        }

        @Test
        @DisplayName("The host alone tells the match's state, its rules and the answers")
        void testHostChannels() {
            try (ArenaRoom room = new ArenaRoom(10, 3)) {
                room.seat(MAP, CONQUEST);

                byte[] alone = ArenaRoom.createPacket(17, 1).put(4, (byte) 1).array();
                byte[] state = ArenaRoom.createPacket(5, 0x4E8).put(4 + 0xC, (byte) 0x80).array();
                byte[] answer = ArenaRoom.createPacket(21, 0xF8).put(4, (byte) 1).array();

                for (byte[] packet : new byte[][]{alone, state, answer}) {
                    Assertions.assertTrue(room.send(0, 1, packet));
                    Assertions.assertFalse(room.send(1, -1, packet));
                }

                byte[] join = ArenaRoom.createPacket(19, 0x58).put(4, (byte) 1).array();

                Assertions.assertTrue(room.send(1, 0, join));
                Assertions.assertFalse(room.send(1, 2, join));
            }
        }

        @Test
        @DisplayName("Every size but the game's own is refused")
        void testWrongSizes() {
            try (ArenaRoom room = new ArenaRoom(10, 3)) {
                room.seat(MAP, CONQUEST);

                // Each row is a channel and its message's size.
                int[][] sizes = {{0, 0x1C}, {2, 3}, {5, 0x4E8}, {9, 0x20}, {10, 0x20}, {11, 8}, {12, 12}, {15, 0x10}, {16, 1}, {17, 1}, {20, 0x20}, {22, 4}, {23, 0x58}};

                for (int[] row : sizes) {
                    Assertions.assertTrue(room.send(0, -1, ArenaRoom.createPacket(row[0], row[1]).array()), "channel " + row[0]);
                    Assertions.assertFalse(room.send(0, -1, ArenaRoom.createPacket(row[0], row[1] - 1).array()), "channel " + row[0]);
                    Assertions.assertFalse(room.send(0, -1, ArenaRoom.createPacket(row[0], row[1] + 1).array()), "channel " + row[0]);
                }

                for (int channel : new int[]{6, 7, 8, 18, 24, 255})
                    Assertions.assertFalse(room.send(0, -1, ArenaRoom.createPacket(channel, 0x100).array()), "channel " + channel);
            }
        }
    }

    @Nested
    @DisplayName("Room Of 24 Tests")
    class WideTests {

        @Test
        @DisplayName("The settings need the half with the other slots right before them")
        void testSettingsHalves() {
            try (ArenaRoom room = new ArenaRoom(24, 24)) {
                int[] clients = IntStream.range(0, 24).toArray();
                byte[] settings = ArenaRoom.createSettings(MAP, CONQUEST, Arrays.copyOf(clients, 10));

                Assertions.assertFalse(room.send(0, -1, settings));
                Assertions.assertTrue(room.send(0, 1, ArenaRoom.createWideSettings(clients)));
                Assertions.assertTrue(room.getRelay().hasPendingPair());
                Assertions.assertFalse(room.send(0, -1, settings));
                room.seat(MAP, CONQUEST);

                Assertions.assertEquals(24, room.getRelay().getSeats().size());
                Assertions.assertEquals(1, room.getRelay().getTeam(room.getMember(23)));
            }
        }

        @Test
        @DisplayName("Players past sixteen are named by the fifth bit")
        void testLargeNumbers() {
            try (ArenaRoom room = new ArenaRoom(24, 24)) {
                room.seat(MAP, CONQUEST);

                byte[] shot = ArenaRoom.createPacket(14, 0x28).put(6, (byte) 20).putInt(12, 4 << 28 | 1 << 23 | 1).array();
                byte[] push = ArenaRoom.createPacket(15, 0x10).put(4 + 13, (byte) (3 << 4 | 4)).put(4 + 15, (byte) 20).array();

                Assertions.assertTrue(room.send(20, -1, shot));
                Assertions.assertFalse(room.send(4, -1, shot));
                Assertions.assertTrue(room.send(2, -1, push));
                push[4 + 15] = 21;
                Assertions.assertFalse(room.send(2, -1, push));
            }
        }

        @Test
        @DisplayName("The match's state follows the scores of the other players")
        void testScoreHalves() {
            try (ArenaRoom room = new ArenaRoom(24, 24)) {
                room.seat(MAP, CONQUEST);
                room.getParty().setState(MatchState.STARTED, false);

                byte[] state = ArenaRoom.createPacket(5, 0x4E8).put(4 + 0xC, (byte) 0x80).array();
                byte[] scores = new byte[2 + 120 * 14];

                scores[0] = 5;
                scores[1] = 24;

                Assertions.assertFalse(room.send(0, -1, state));
                Assertions.assertTrue(room.send(0, -1, scores));
                Assertions.assertTrue(room.send(0, -1, state));
                Assertions.assertFalse(room.send(0, -1, state));

                scores[1] = 23;
                Assertions.assertFalse(room.send(0, -1, scores));
            }
        }

        @Test
        @DisplayName("A room of ten takes neither half")
        void testNarrowRoom() {
            try (ArenaRoom room = new ArenaRoom(10, 3)) {
                byte[] scores = new byte[2 + 120 * 14];

                scores[0] = 5;
                scores[1] = 24;

                Assertions.assertFalse(room.send(0, -1, ArenaRoom.createWideSettings(0, 1, 2)));
                Assertions.assertFalse(room.send(0, -1, scores));
            }
        }
    }
}
