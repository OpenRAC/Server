package com.openrac.server.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.relay.RelayKind;
import com.openrac.common.net.packets.model.relay.RoomChannel;
import com.openrac.common.net.packets.out.RelayPacket;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.server.Client;
import com.openrac.server.ClientTestCase;
import com.openrac.server.game.relay.DropReason;
import com.openrac.server.game.relay.RelayPayloads;
import com.openrac.server.game.relay.RelayStats;
import com.openrac.server.system.constants.RelayConstants;

import java.util.List;
import java.util.function.IntFunction;

/**
 * Checks who a relayed frame reaches, and which frames the server drops.
 */

@DisplayName("Relay Controller Tests")
class RelayControllerTests extends ClientTestCase {
    @Nested
    @DisplayName("Target Tests")
    class TargetTests {
        @Test
        @DisplayName("A member's broadcast reaches every other member, the host included")
        void testBroadcast() {
            Client host = connect("Ratchet");
            Client first = connect("Clank");
            Client second = connect("Qwark");

            gather(host, first, second);

            first.send(new RelayPacket(NetworkConstants.BROADCAST, new byte[] {1, 2, 3}));

            for (Client other : List.of(host, second)) {
                InputBuffer payload = other.receive(Packets.RELAY);

                Assertions.assertEquals(first.id, payload.readInt());
                Assertions.assertArrayEquals(new byte[] {1, 2, 3}, payload.readRemainingBytes());
            }

            first.assertSilent();
        }

        @Test
        @DisplayName("A relay to one member reaches only that member")
        void testDirected() {
            Client host = connect("Ratchet");
            Client first = connect("Clank");
            Client second = connect("Qwark");

            gather(host, first, second);

            first.send(new RelayPacket(second.id, new byte[] {9}));

            InputBuffer payload = second.receive(Packets.RELAY);

            Assertions.assertEquals(first.id, payload.readInt());
            Assertions.assertArrayEquals(new byte[] {9}, payload.readRemainingBytes());

            host.assertSilent();
            first.assertSilent();
        }

        @Test
        @DisplayName("A relay outside a party goes nowhere")
        void testOutsideParty() {
            Client loner = connect("Ratchet");

            loner.send(new RelayPacket(NetworkConstants.BROADCAST, new byte[] {1}));

            loner.assertSilent();
            Assertions.assertTrue(loner.channel.isActive());
        }
    }

    @Nested
    @DisplayName("Rate Tests")
    class RateTests {
        @Test
        @DisplayName("Events past the movement rate all arrive, in order, and the sender stays")
        void testReliable() {
            Client[] party = connectPair();
            int count = RelayConstants.RELAY_BURST * 2;

            for (int i = 0; i < count; i++) {
                // Channel 7 spawns and objects alternate.
                byte[] payload = i % 2 == 0 ? RelayPayloads.createRoom(RoomChannel.UNIT_MESSAGE, i) : RelayPayloads.create(RelayKind.OBJECT, i);

                party[0].send(new RelayPacket(NetworkConstants.BROADCAST, payload));
            }

            List<byte[]> got = party[1].receiveRelays();

            Assertions.assertEquals(count, got.size());

            // Each relay kind keeps its sequence byte at its own offset.
            for (int i = 0; i < count; i++) Assertions.assertEquals((byte) i, got.get(i)[i % 2 == 0 ? 4 : 1]);

            Assertions.assertTrue(party[0].channel.isActive());
            Assertions.assertEquals(0, getStats(party[0]).getDrops(DropReason.RATE));
        }

        @Test
        @DisplayName("Movement past its rate is dropped and counted, and the sender stays")
        void testReplaceable() {
            checkMovement(tag -> RelayPayloads.createMovement(0, tag));
        }

        @Test
        @DisplayName("Typed movement without reliable flags is replaceable like plain movement")
        void testTypedReplaceable() {
            checkMovement(tag -> RelayPayloads.createTypedMovement(0, tag));
        }

        private void checkMovement(IntFunction<byte[]> frame) {
            Client[] party = connectPair();
            RelayStats sender = getStats(party[0]);
            int sent = 0;
            // Credits refill while the pipeline runs. Stop before the independent flood limit.
            while (sender.getDrops(DropReason.RATE) < 10 && sent < RelayConstants.RELAY_FLOOD_BURST) {
                party[0].send(new RelayPacket(NetworkConstants.BROADCAST, frame.apply(sent)));
                sent++;
            }

            int received = party[1].receiveRelays().size();
            Assertions.assertTrue(received >= RelayConstants.RELAY_BURST);
            Assertions.assertEquals(10, sender.getDrops(DropReason.RATE));
            Assertions.assertEquals(0, sender.getDrops(DropReason.FLOOD));
            Assertions.assertEquals(sent, received + sender.getDrops(DropReason.RATE));
            Assertions.assertTrue(party[0].channel.isActive());
        }

        @Test
        @DisplayName("Typed movement sent with reliable flags all arrives")
        void testTypedReliable() {
            Client[] party = connectPair();
            int count = RelayConstants.RELAY_BURST + 10;

            for (int i = 0; i < count; i++) party[0].send(new RelayPacket(NetworkConstants.BROADCAST, RelayPayloads.createTypedMovement(0x40, i)));

            Assertions.assertEquals(count, party[1].receiveRelays().size());
            Assertions.assertEquals(0, getStats(party[0]).getDrops(DropReason.RATE));
        }

        @Test
        @DisplayName("A frame with no kind is never rate dropped")
        void testUnknown() {
            Client[] party = connectPair();
            int count = RelayConstants.RELAY_BURST + 10;

            for (int i = 0; i < count; i++) party[0].send(new RelayPacket(NetworkConstants.BROADCAST, new byte[] {(byte) 0xEE, (byte) i}));

            Assertions.assertEquals(count, party[1].receiveRelays().size());
        }

        @Test
        @DisplayName("A flood past every game's bytes is struck, then closed")
        void testFlood() {
            Client[] party = connectPair();
            RelayStats sender = getStats(party[0]);
            byte[] payload = new byte[RelayConstants.MAX_RELAY_LENGTH];
            int sent = 0;

            payload[0] = (byte) RelayKind.OBJECT.ordinal();

            // The buckets refill while the test sends, so it sends until closed.
            while (party[0].channel.isActive() && sent < 100_000) {
                party[0].send(new RelayPacket(NetworkConstants.BROADCAST, payload));
                sent++;
            }

            Assertions.assertFalse(party[0].channel.isActive());
            Assertions.assertTrue(sender.getDrops(DropReason.FLOOD) > 0);
        }
    }

    @Nested
    @DisplayName("Check Tests")
    class CheckTests {
        @Test
        @DisplayName("A room packet past the game's inbox is dropped, and the link stays")
        void testOversized() {
            Client[] party = connectPair();
            byte[] fits = new byte[1 + NetworkConstants.MAX_ROOM_PACKET_LENGTH];
            byte[] over = new byte[2 + NetworkConstants.MAX_ROOM_PACKET_LENGTH];

            fits[0] = (byte) RelayKind.ROOM_PACKET.ordinal();
            over[0] = (byte) RelayKind.ROOM_PACKET.ordinal();

            party[0].send(new RelayPacket(NetworkConstants.BROADCAST, over));
            party[0].send(new RelayPacket(NetworkConstants.BROADCAST, fits));

            Assertions.assertEquals(fits.length, party[1].receiveRelays().get(0).length);
            Assertions.assertEquals(1, getStats(party[0]).getDrops(DropReason.SIZE));
            Assertions.assertTrue(party[0].channel.isActive());
        }

        @Test
        @DisplayName("Any other frame past the relay limit is dropped")
        void testOversizedOther() {
            Client[] party = connectPair();
            byte[] over = new byte[RelayConstants.MAX_RELAY_LENGTH + 1];

            over[0] = (byte) RelayKind.OBJECT.ordinal();
            party[0].send(new RelayPacket(NetworkConstants.BROADCAST, over));

            party[1].assertSilent();
            Assertions.assertEquals(1, getStats(party[0]).getDrops(DropReason.SIZE));
        }

        @Test
        @DisplayName("A host's kind from a member is counted, and relayed while only logged")
        void testAuthority() {
            Client[] party = connectPair();

            party[0].send(new RelayPacket(NetworkConstants.BROADCAST, RelayPayloads.create(RelayKind.ROOM_STATE, 1)));
            party[1].send(new RelayPacket(NetworkConstants.BROADCAST, RelayPayloads.create(RelayKind.ROOM_STATE, 2)));

            Assertions.assertEquals(1, party[1].receiveRelays().size());
            Assertions.assertEquals(0, getStats(party[0]).getDrops(DropReason.AUTHORITY));
            Assertions.assertEquals(1, getStats(party[1]).getDrops(DropReason.AUTHORITY));
            Assertions.assertEquals(1, party[0].receiveRelays().size());
        }

        @Test
        @DisplayName("Frames in and out are counted until the statistics take them")
        void testCounters() {
            Client[] party = connectPair();

            party[0].send(new RelayPacket(NetworkConstants.BROADCAST, RelayPayloads.create(RelayKind.OBJECT, 1)));
            party[1].receiveRelays();

            Assertions.assertEquals(1, getStats(party[0]).getFramesIn());
            Assertions.assertEquals(1, getStats(party[1]).getFramesOut());

            RelayStats.Counts counts = getStats(party[0]).take();

            Assertions.assertEquals(2, counts.bytesIn());
            Assertions.assertEquals(0, getStats(party[0]).getFramesIn());
        }
    }

    /**
     * @param client A client.
     * @return What the server counted of its relayed frames.
     */

    private static RelayStats getStats(Client client) {
        return SessionController.get(client.id).getRelay().getStats();
    }
}
