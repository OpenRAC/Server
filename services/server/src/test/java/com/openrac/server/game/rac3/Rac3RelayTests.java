package com.openrac.server.game.rac3;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.values.ChatChannel;
import com.openrac.common.net.packets.values.Participation;
import com.openrac.server.controllers.ChatController;
import com.openrac.server.game.chat.ChatMessage;
import com.openrac.server.game.chat.PlayerCard;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.relay.RelayFrame;
import com.openrac.server.game.session.Session;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * Ordered membership, directed settings replays, host election and player ownership with real
 * sessions.
 */

@DisplayName("Rac3 Relay Tests")
class Rac3RelayTests {
    private final Session host = new Session(new EmbeddedChannel(), "host", false, true, true);
    private final Session pair = new Session(new EmbeddedChannel(), "pair", false, true, true);

    /**
     * Release the embedded channels.
     */

    @AfterEach
    void finish() {
        ((EmbeddedChannel) host.getChannel()).finishAndReleaseAll();
        ((EmbeddedChannel) pair.getChannel()).finishAndReleaseAll();
    }

    /**
     * Builds a party of the host and the two player pair console.
     *
     * @param width The number of client slots.
     * @return The party with both members admitted.
     */

    private Party room(int width) {
        host.getClient().setPlayers(1);
        pair.getClient().setPlayers(2);
        Party party = new Party("ABC", host, "", "rac3-60-1", width);
        party.add(pair);
        party.admit(pair);
        return party;
    }

    /**
     * Builds a settings object for map 41 with three seated players.
     *
     * @param revision The settings revision.
     * @return The raw settings send.
     */

    private byte[] snapshot(int revision) {
        ByteBuffer b = ByteBuffer.allocate(441);
        b.put((byte) 2).putInt(1).putInt(1).putInt(-1).putInt(0);
        b.putInt(437, revision);
        b.order(ByteOrder.LITTLE_ENDIAN);
        b.putShort(397, (short) 41);
        for (int i = 0; i < 8; i++) b.putShort(241 + i * 2, (short) -1);
        b.putShort(241, (short) 0).putShort(245, (short) 1).putShort(249, (short) 1);
        return b.array();
    }

    /**
     * Builds a unit message with the given header fields.
     *
     * @param length The body size.
     * @param client The sending client index.
     * @param op The op code.
     * @param uid The unit id.
     * @param arg The op argument.
     * @return The raw application send.
     */

    private static byte[] unit(int length, int client, int op, int uid, int arg) {
        ByteBuffer unit = ByteBuffer.allocate(3 + length).order(ByteOrder.LITTLE_ENDIAN);
        unit.put((byte) 1).put((byte) 2).put((byte) 7).putInt(length).putInt(client).putInt(op).putInt(uid).putInt(0).putInt(arg);
        return unit.array();
    }

    @Nested
    @DisplayName("Team Tests")
    class TeamTests {

        @Test
        @DisplayName("Team chat follows accepted settings")
        public void testTeamChatFollowsAcceptedSettings() {
            Party party = room(8);
            host.setParty(party);
            pair.setParty(party);
            PlayerCard card = new PlayerCard(1, "", 0, "1", "abc", false, "none", false);
            host.setCard(card);
            pair.setCard(card);
            EmbeddedChannel a = (EmbeddedChannel) host.getChannel();
            EmbeddedChannel b = (EmbeddedChannel) pair.getChannel();

            for (int revision = 1; revision <= 3; revision++) {
                byte[] gs = snapshot(revision);
                // Later revisions move the pair onto the host's team.
                if (revision >= 2) gs[225 + 4] = 1;
                // The last revision seats the second pair player too.
                if (revision == 3) gs[225 + 8] = 1;
                Assertions.assertTrue(party.getRelay().relay(host, 0, new RelayFrame(host, gs), gs));
                OutgoingPacket roster = a.readOutbound();
                Assertions.assertEquals(Packets.ROSTER.ordinal(), roster.toByteArray()[0]);
                Assertions.assertSame(roster, b.readOutbound());
                // Consume the settings broadcast before checking team delivery.
                b.readOutbound();

                ChatController.send(host, ChatChannel.TEAM, new ChatMessage(revision, 3));
                OutgoingPacket echo = a.readOutbound();
                Assertions.assertEquals(Packets.CHAT2.ordinal(), echo.toByteArray()[0]);
                // Only the first revision puts the pair on the host's team.
                if (revision == 1) Assertions.assertSame(echo, b.readOutbound());
                else Assertions.assertNull(b.readOutbound());

                ChatController.send(pair, ChatChannel.TEAM, new ChatMessage(revision, 6));
                // Only the first revision puts the pair on the host's team.
                if (revision == 1) Assertions.assertNotNull(a.readOutbound());
                else Assertions.assertNull(a.readOutbound());
                // The pair console shares a team with itself only from revision 2.
                if (revision == 2) Assertions.assertNull(b.readOutbound());
                else Assertions.assertNotNull(b.readOutbound());
            }
        }

        @Test
        @DisplayName("Only complete teams share a console")
        public void testOnlyCompleteTeamsShareAConsole() {
            Party party = room(8);
            Rac3Relay guard = new Rac3Relay(party);
            Assertions.assertEquals(-1, guard.getTeam(pair));
            Assertions.assertTrue(guard.accept(host, 0, snapshot(1)));
            Assertions.assertEquals(0, guard.getTeam(pair));
            Assertions.assertEquals(new Party.Seat(pair.getId(), 1, 4, 0), guard.getSeats().get(2));

            byte[] next = snapshot(2);
            next[225 + 4] = 1;
            Assertions.assertFalse(guard.accept(pair, 0, next));
            Assertions.assertEquals(0, guard.getTeam(pair));
            Assertions.assertTrue(guard.accept(host, 0, next));
            Assertions.assertEquals(-1, guard.getTeam(pair));

            next = snapshot(3);
            next[225 + 4] = next[225 + 8] = 1;
            Assertions.assertTrue(guard.accept(host, 0, next));
            Assertions.assertEquals(1, guard.getTeam(pair));
            guard.leave(pair);
            Assertions.assertEquals(-1, guard.getTeam(pair));
            Assertions.assertEquals(1, guard.getSeats().size());
        }
    }

    @Nested
    @DisplayName("Settings Tests")
    class SettingsTests {

        @Test
        @DisplayName("Slots and releases follow their owners")
        public void testSlotsAndReleases() {
            Party party = room(8);
            Rac3Relay guard = new Rac3Relay(party);
            byte[] gs = snapshot(0);
            byte[] pad = new byte[36];
            pad[0] = 10;
            pad[2] = 2;
            pad[3] = 9;
            pad[27] = 2;

            Assertions.assertFalse(guard.accept(pair, 0, pad));
            Assertions.assertFalse(guard.accept(pair, 0, gs));
            Assertions.assertTrue(guard.accept(host, 0, Arrays.copyOf(gs, 437)));
            Assertions.assertTrue(guard.accept(pair, 0, pad));
            Assertions.assertFalse(guard.accept(host, 0, pad));
            Assertions.assertTrue(guard.accept(host, 0, snapshot(2)));
            Assertions.assertFalse(guard.accept(host, 0, snapshot(1)));

            byte[] command = new byte[31];
            command[0] = 1;
            command[1] = 2;
            command[3] = 1;
            Assertions.assertFalse(guard.accept(pair, 0, command));
            command[3] = 4;
            Assertions.assertTrue(guard.accept(pair, 0, command));

            ByteBuffer player = ByteBuffer.allocate(161);
            player.put((byte) 2).putInt(65537).putInt(0).putInt(1).putInt(1);
            player.order(ByteOrder.LITTLE_ENDIAN).putInt(73, 0x10000001).putInt(101, 4);
            Assertions.assertFalse(guard.accept(host, 0, player.array()));
            Assertions.assertTrue(guard.accept(pair, 0, player.array()));
            player.putInt(101, 2);
            Assertions.assertFalse(guard.accept(pair, 0, player.array()));
            byte[] release = {3, 0, 1, 0, 1};
            Assertions.assertFalse(guard.accept(host, 0, release));
            Assertions.assertTrue(guard.accept(pair, 0, release));
            Assertions.assertFalse(guard.accept(pair, 0, release));
            guard.leave(pair);
            Assertions.assertFalse(guard.accept(pair, 0, pad));
        }

        @Test
        @DisplayName("A split snapshot needs both halves and survives an election")
        public void testSplitSnapshotAndElection() {
            Party party = room(9);
            Rac3Relay guard = new Rac3Relay(party);
            byte[] wide = new byte[745];
            wide[0] = 4;
            wide[4] = 1;
            wide[744] = 3;
            Arrays.fill(wide, 453, 485, (byte) -1);
            byte[] base = snapshot(3);
            int to = pair.getId();

            Assertions.assertFalse(guard.accept(host, to, base));
            Assertions.assertTrue(guard.accept(host, to, wide));
            Assertions.assertFalse(guard.accept(host, 0, base));
            Assertions.assertTrue(guard.accept(host, to, wide));
            Assertions.assertFalse(guard.accept(host, to, snapshot(4)));
            Assertions.assertTrue(guard.accept(host, to, wide));
            Assertions.assertTrue(guard.accept(host, to, base));

            byte[] movement = new byte[36];
            movement[0] = 10;
            movement[2] = 2;
            movement[3] = 9;
            wide[744] = 4;
            Assertions.assertTrue(guard.accept(host, to, wide));
            Assertions.assertTrue(guard.accept(host, 0, movement, true));
            Assertions.assertTrue(guard.accept(host, to, snapshot(4)));
            wide[744] = 3;
            Assertions.assertTrue(guard.accept(host, to, wide));
            party.changeHost(pair);
            guard.elect();
            base[16] = 1;
            Assertions.assertFalse(guard.accept(pair, 0, base));
            Assertions.assertTrue(guard.accept(pair, 0, wide));
            Assertions.assertTrue(guard.accept(pair, 0, base));
        }

        @Test
        @DisplayName("An elected host inherits the departed host's settings")
        public void testElectedHostInheritsDeparted() {
            Party party = room(8);
            Session third = new Session(new EmbeddedChannel(), "third", false, true, true);
            third.getClient().setPlayers(1);
            party.add(third);
            party.admit(third);
            Rac3Relay guard = new Rac3Relay(party);
            Assertions.assertTrue(guard.accept(host, 0, snapshot(1)));
            party.setState(MatchState.STARTED, false);

            // The successor republishes before it removes the departed host.
            party.remove(host, Participation.LEFT);
            guard.leave(host);
            party.changeHost(pair);
            guard.elect();
            byte[] inherited = snapshot(1);
            inherited[16] = 1;
            Assertions.assertTrue(guard.accept(pair, 0, inherited));
            // A running match still keeps a present member's slot from another.
            byte[] taken = snapshot(2);
            taken[16] = 1;
            ByteBuffer.wrap(taken).order(ByteOrder.LITTLE_ENDIAN).putShort(245, (short) 2);
            Assertions.assertFalse(guard.accept(pair, 0, taken));
            ((EmbeddedChannel) third.getChannel()).finishAndReleaseAll();
        }
    }

    @Nested
    @DisplayName("Large Room Tests")
    class LargeRoomTests {

        /**
         * Builds a shot.
         *
         * @param slot The byte that names the player.
         * @return The raw send.
         */

        private static byte[] shot(int slot) {
            byte[] shot = new byte[39];
            shot[0] = 1;
            shot[1] = 2;
            shot[2] = 14;
            shot[5] = (byte) slot;
            return shot;
        }

        /**
         * Builds a push.
         *
         * @param low The four bits the game has for the target.
         * @param slot The whole slot in the last byte.
         * @return The raw send.
         */

        private static byte[] push(int low, int slot) {
            byte[] push = new byte[19];
            push[0] = 1;
            push[1] = 2;
            push[2] = 15;
            push[16] = (byte) low;
            push[18] = (byte) slot;
            return push;
        }

        /**
         * Builds the second half of the settings.
         *
         * @param length The size of the send.
         * @return The raw send.
         */

        private static byte[] wide(int length) {
            byte[] wide = new byte[length];
            wide[0] = 4;
            wide[4] = 1;
            Arrays.fill(wide, 453, 485, (byte) -1);
            return wide;
        }

        @Test
        @DisplayName("Players past sixteen are told from those sixteen below them")
        public void testFifthBit() {
            Party party = room(24);
            Rac3Relay guard = new Rac3Relay(party);
            Session last = new Session(new EmbeddedChannel(), "last", false, true, true);

            // The host is client 0 and the pair's console client 1.
            for (int client = 2; client <= 17; client++) {
                last = new Session(new EmbeddedChannel(), "p" + client, false, true, true);
                last.getClient().setPlayers(1);
                party.add(last);
                party.admit(last);
            }

            Assertions.assertEquals(17, party.getSlot(last));

            byte[] wide = wide(753);
            ByteBuffer.wrap(wide).order(ByteOrder.LITTLE_ENDIAN).putShort(453 + 10 * 2, (short) 17);
            Assertions.assertTrue(guard.accept(host, 0, wide));
            byte[] settings = snapshot(0);
            ByteBuffer.wrap(settings).order(ByteOrder.LITTLE_ENDIAN).putShort(397, (short) 40);
            Assertions.assertTrue(guard.accept(host, 0, settings));
            party.setState(MatchState.STARTED, false);

            // The pair has slot 2, client 17 slot 18: neither fires as the other.
            Assertions.assertTrue(guard.accept(last, 0, shot(18)));
            Assertions.assertFalse(guard.accept(last, 0, shot(2)));
            Assertions.assertFalse(guard.accept(pair, 0, shot(18)));
            Assertions.assertTrue(guard.accept(pair, 0, shot(2)));
            Assertions.assertFalse(guard.accept(last, 0, shot(18 | 32)));

            // Its ids carry bit 23.
            byte[] unit = unit(52, 17, 0, 0x12800001, 0x109A);
            ByteBuffer.wrap(unit).order(ByteOrder.LITTLE_ENDIAN).putInt(51, -1);
            Assertions.assertTrue(guard.accept(last, 0, unit));
            ByteBuffer.wrap(unit).order(ByteOrder.LITTLE_ENDIAN).putInt(15, 0x12000001);
            Assertions.assertFalse(guard.accept(last, 0, unit));

            // A push names its target twice, and both must agree.
            Assertions.assertTrue(guard.accept(pair, 0, push(2, 18)));
            Assertions.assertFalse(guard.accept(pair, 0, push(3, 18)));
            Assertions.assertFalse(guard.accept(pair, 0, push(8, 24)));
        }

        @Test
        @DisplayName("Rooms of sixteen read the bytes as they always have")
        public void testSixteen() {
            Party party = room(16);
            Rac3Relay guard = new Rac3Relay(party);

            Assertions.assertFalse(guard.accept(host, 0, wide(753)));
            Assertions.assertTrue(guard.accept(host, 0, wide(741)));
            Assertions.assertTrue(guard.accept(host, 0, snapshot(0)));

            // Whatever an older game leaves in a push's last byte says nothing.
            Assertions.assertTrue(guard.accept(pair, 0, push(1, 0xcd)));
            Assertions.assertFalse(guard.accept(pair, 0, shot(18)));
            Assertions.assertTrue(guard.accept(pair, 0, shot(2)));
        }
    }

    @Nested
    @DisplayName("Unit Tests")
    class UnitTests {

        @Test
        @DisplayName("Map and unit authority follow creators and consoles")
        public void testMapAndUnitAuthority() {
            Party party = room(8);
            Rac3Relay guard = new Rac3Relay(party);
            byte[] create = unit(52, 1, 0, 0x12000001, 0x109A);
            ByteBuffer.wrap(create).order(ByteOrder.LITTLE_ENDIAN).putInt(51, -1);

            Assertions.assertFalse(guard.accept(pair, 0, create));
            byte[] crater = snapshot(1);
            crater[397] = 40;
            Assertions.assertTrue(guard.accept(host, 0, crater));
            party.setState(MatchState.STARTED, false);
            Assertions.assertFalse(guard.accept(host, 0, snapshot(2)));

            // A create names its sender in the header and in the UID.
            Assertions.assertFalse(guard.accept(host, 0, create));
            Assertions.assertTrue(guard.accept(pair, 0, create));
            Assertions.assertFalse(guard.accept(pair, 0, unit(52, 1, 0, 0x02000001, 0x109A)));
            // Map 40 is no group map: no Shock Droids, no groups.
            Assertions.assertFalse(guard.accept(pair, 0, unit(68, 1, 0, 0x12000002, 0x109D)));
            Assertions.assertFalse(guard.accept(pair, 0, unit(24, 1, 3, 0x12000002, 0)));

            // Any console destroys a unit it sees die, once or twice.
            Assertions.assertTrue(guard.accept(host, 0, unit(24, 0, 2, 0x12000001, 0x12000001)));
            Assertions.assertTrue(guard.accept(pair, 0, unit(24, 1, 2, 0x12000001, 0x12000001)));
            Assertions.assertTrue(guard.accept(host, 0, unit(24, 0, 2, 0x12000001, 0x12000001)));

            // A Shock Droid's target console sends its updates without a handoff.
            Assertions.assertTrue(guard.accept(host, 0, unit(40, 0, 1, 0x12000003, 7)));
            // Handoffs, requests and claims name their sender or its successor.
            Assertions.assertTrue(guard.accept(host, 0, unit(28, 0, 5, 0x12000003, 1)));
            Assertions.assertTrue(guard.accept(pair, 0, unit(28, 1, 4, 0x02000004, 1)));
            Assertions.assertFalse(guard.accept(pair, 0, unit(28, 1, 4, 0x02000004, 0)));
            Assertions.assertTrue(guard.accept(pair, 0, unit(24, 1, 6, 0x02000004, 1)));
            Assertions.assertFalse(guard.accept(pair, 0, unit(24, 0, 6, 0x02000004, 0)));
        }

        @Test
        @DisplayName("Kills by units and unset maps are accepted")
        public void testKillsAndUnsetMap() {
            Party party = room(8);
            Rac3Relay guard = new Rac3Relay(party);
            Assertions.assertTrue(guard.accept(host, 0, snapshot(1)));
            party.setState(MatchState.STARTED, false);

            // A player killed by a unit names its class as -10..-7 (func_L39_0066F558).
            for (int killer : new int[] {0xF6, 0xF9, 0xFF, 0}) {
                Assertions.assertTrue(guard.accept(pair, 0, new byte[] {1, 2, 4, (byte) killer, 0, 2, 0, 5, 0, 0, 0, 1, 0, 0, 0x12}), "killer " + killer);
            }

            Assertions.assertFalse(guard.accept(pair, 0, new byte[] {1, 2, 4, (byte) 0xF5, 0, 2, 0, 5, 0, 0, 0, 1, 0, 0, 0x12}));
            Assertions.assertFalse(guard.accept(pair, 0, new byte[] {1, 2, 4, (byte) 0xF6, 0, 0, 0, 5, 0, 0, 0, 1, 0, 0, 0x12}));

            // A new host's first snapshot has no map and no receiver.
            Party alone = new Party("DEF", host, "", "rac3-60-1", 8);
            Rac3Relay first = new Rac3Relay(alone);
            byte[] unset = snapshot(0);
            ByteBuffer.wrap(unset).order(ByteOrder.LITTLE_ENDIAN).putShort(397, (short) 0x7F9);
            Assertions.assertTrue(first.accept(host, 0, unset));
            Assertions.assertFalse(guard.accept(host, 0, unset));
        }

        @Test
        @DisplayName("A send to a departed target is accepted")
        public void testDepartedTarget() {
            Party party = room(8);
            Rac3Relay guard = new Rac3Relay(party);
            Assertions.assertTrue(guard.accept(host, 0, snapshot(1)));
            party.setState(MatchState.STARTED, false);
            byte[] talking = {1, 2, 19, 1, 0, 0, 0};

            Assertions.assertTrue(guard.accept(pair, host.getId(), talking));
            // Sent to a departed host: nobody receives it, and it is valid.
            Assertions.assertTrue(guard.accept(pair, 9999, talking));
            Assertions.assertFalse(guard.accept(pair, pair.getId(), talking));
        }
    }
}
