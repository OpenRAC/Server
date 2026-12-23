package com.openrac.server;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.RelayKind;
import com.openrac.net.packets.RoomChannel;
import com.openrac.net.packets.out.RelayPacket;
import com.openrac.server.relay.DropReason;
import com.openrac.server.relay.RelayStats;

import java.util.ArrayList;
import java.util.List;

/**
 * Runs Up Your Arsenal's relay on the real pipeline: which frames a sender's rate may drop, the
 * limits that close a flood, what a receiver that stops reading gets, and the drop counters.
 */

public class RelayFlowTests {
    private static final int STREAM_ORDINAL = 0x1A; // Where channel 9's local player bit sits in a payload.

    private final List<Client> clients = new ArrayList<>();

    /**
     * Disconnects every client, which also ends their parties.
     */

    @AfterEach
    public void closeClients() {
        for (Client client : clients) client.channel.close();
    }

    /**
     * Connects a player and says hello.
     * @param name The display name.
     * @return The greeted client.
     */

    private Client connect(String name) {
        Client client = new Client();

        clients.add(client);
        client.hello(name);

        return client;
    }

    /**
     * Builds a party of a host and one member, and drains the join notice.
     * @return The host, then the member.
     */

    private Client[] pair() {
        Client host = connect("Ratchet");
        Client member = connect("Clank");

        member.join(host.create(), 2);
        host.receiveParty(Opcodes.Party.JOINED);

        return new Client[] {host, member};
    }

    /**
     * Builds a room packet on one of the game's channels.
     * @param channel The channel.
     * @param tag A byte that tells frames apart.
     * @return The relay payload.
     */

    private static byte[] room(RoomChannel channel, int tag) {
        byte[] payload = new byte[0x30];

        payload[0] = (byte) RelayKind.ROOM_PACKET.ordinal();
        payload[1] = (byte) NetworkConstants.ROOM_CHANNEL_CLASS;
        payload[2] = (byte) channel.ordinal();
        payload[4] = (byte) tag;

        return payload;
    }

    /**
     * Builds a channel 9 movement frame of one of a console's two players.
     * @param player The local player, 0 or 1.
     * @param tag A byte that tells frames apart.
     * @return The relay payload.
     */

    private static byte[] movement(int player, int tag) {
        byte[] payload = room(RoomChannel.PLAYER_STATE_STREAM, tag);

        payload[STREAM_ORDINAL] = (byte) (player << 1);

        return payload;
    }

    /**
     * Builds a typed channel 9 movement frame: the send flags sit between the kind and the class.
     * @param flags The game's send flags.
     * @param tag A byte that tells frames apart.
     * @return The relay payload.
     */

    private static byte[] typedMovement(int flags, int tag) {
        byte[] plain = movement(0, tag);
        byte[] payload = new byte[plain.length + 1];

        payload[0] = (byte) RelayKind.TYPED.ordinal();
        payload[1] = (byte) flags;
        System.arraycopy(plain, 1, payload, 2, plain.length - 1);

        return payload;
    }

    /**
     * Builds a payload of a relay kind with nothing after it but a tag.
     * @param kind The kind.
     * @param tag A byte that tells frames apart.
     * @return The relay payload.
     */

    private static byte[] kind(RelayKind kind, int tag) {
        return new byte[] {(byte) kind.ordinal(), (byte) tag};
    }

    /**
     * @param client A greeted client.
     * @return The server's counters for its session.
     */

    private static RelayStats stats(Client client) {
        return SessionRegistry.get(client.id).getStats();
    }

    /**
     * Makes a client's connection stop or start taking writes, as a full socket would.
     * @param client The client.
     * @param writable Whether it takes writes.
     */

    private static void setWritable(Client client, boolean writable) {
        client.channel.unsafe().outboundBuffer().setUserDefinedWritability(1, writable);

        // The change reaches the pipeline as a task of the channel's loop.
        client.channel.runPendingTasks();
    }

    @Nested
    @DisplayName("Rate Tests")
    class RateTests {

        @Test
        @DisplayName("Events past the movement rate all arrive, in order, and the sender stays")
        public void testReliable() {
            Client[] party = pair();
            int count = Constants.RELAY_BURST * 2;

            for (int i = 0; i < count; i++) {
                // Channel 7 spawns and objects alternate.
                byte[] payload = i % 2 == 0 ? room(RoomChannel.UNIT_MESSAGE, i) : kind(RelayKind.OBJECT, i);

                party[0].send(new RelayPacket(NetworkConstants.BROADCAST, payload));
            }

            List<byte[]> got = party[1].receiveRelays();

            Assertions.assertEquals(count, got.size());

            // Each relay kind keeps its sequence byte at its own offset.
            for (int i = 0; i < count; i++) Assertions.assertEquals((byte) i, got.get(i)[i % 2 == 0 ? 4 : 1]);

            Assertions.assertTrue(party[0].channel.isActive());
            Assertions.assertEquals(0, stats(party[0]).getDrops(DropReason.RATE));
        }

        @Test
        @DisplayName("Movement past its rate is dropped and counted, and the sender stays")
        public void testReplaceable() {
            checkMovement(tag -> movement(0, tag));
        }

        @Test
        @DisplayName("Typed movement without reliable flags is replaceable like plain movement")
        public void testTypedReplaceable() {
            checkMovement(tag -> typedMovement(0, tag));
        }

        private void checkMovement(java.util.function.IntFunction<byte[]> frame) {
            Client[] party = pair();
            RelayStats sender = stats(party[0]);
            int sent = 0;
            // Credits refill while the pipeline runs. Stop before the independent flood limit.
            while (sender.getDrops(DropReason.RATE) < 10 && sent < Constants.RELAY_FLOOD_BURST) {
                party[0].send(new RelayPacket(NetworkConstants.BROADCAST, frame.apply(sent)));
                sent++;
            }

            int received = party[1].receiveRelays().size();
            Assertions.assertTrue(received >= Constants.RELAY_BURST);
            Assertions.assertEquals(10, sender.getDrops(DropReason.RATE));
            Assertions.assertEquals(0, sender.getDrops(DropReason.FLOOD));
            Assertions.assertEquals(sent, received + sender.getDrops(DropReason.RATE));
            Assertions.assertTrue(party[0].channel.isActive());
        }

        @Test
        @DisplayName("Typed movement sent with reliable flags all arrives")
        public void testTypedReliable() {
            Client[] party = pair();
            int count = Constants.RELAY_BURST + 10;

            for (int i = 0; i < count; i++) party[0].send(new RelayPacket(NetworkConstants.BROADCAST, typedMovement(0x40, i)));

            Assertions.assertEquals(count, party[1].receiveRelays().size());
            Assertions.assertEquals(0, stats(party[0]).getDrops(DropReason.RATE));
        }

        @Test
        @DisplayName("A frame with no kind is never rate dropped")
        public void testUnknown() {
            Client[] party = pair();
            int count = Constants.RELAY_BURST + 10;

            for (int i = 0; i < count; i++) party[0].send(new RelayPacket(NetworkConstants.BROADCAST, new byte[] {(byte) 0xEE, (byte) i}));

            Assertions.assertEquals(count, party[1].receiveRelays().size());
        }

        @Test
        @DisplayName("A flood past every game's bytes is struck, then closed")
        public void testFlood() {
            Client[] party = pair();
            RelayStats sender = stats(party[0]);
            byte[] payload = new byte[Constants.MAX_RELAY_LENGTH];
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
        public void testOversized() {
            Client[] party = pair();
            byte[] fits = new byte[1 + NetworkConstants.MAX_ROOM_PACKET_LENGTH];
            byte[] over = new byte[2 + NetworkConstants.MAX_ROOM_PACKET_LENGTH];

            fits[0] = (byte) RelayKind.ROOM_PACKET.ordinal();
            over[0] = (byte) RelayKind.ROOM_PACKET.ordinal();

            party[0].send(new RelayPacket(NetworkConstants.BROADCAST, over));
            party[0].send(new RelayPacket(NetworkConstants.BROADCAST, fits));

            Assertions.assertEquals(fits.length, party[1].receiveRelays().get(0).length);
            Assertions.assertEquals(1, stats(party[0]).getDrops(DropReason.SIZE));
            Assertions.assertTrue(party[0].channel.isActive());
        }

        @Test
        @DisplayName("Any other frame past the relay limit is dropped")
        public void testOversizedOther() {
            Client[] party = pair();
            byte[] over = new byte[Constants.MAX_RELAY_LENGTH + 1];

            over[0] = (byte) RelayKind.OBJECT.ordinal();
            party[0].send(new RelayPacket(NetworkConstants.BROADCAST, over));

            party[1].assertSilent();
            Assertions.assertEquals(1, stats(party[0]).getDrops(DropReason.SIZE));
        }

        @Test
        @DisplayName("A host's kind from a member is counted, and relayed while only logged")
        public void testAuthority() {
            Client[] party = pair();

            party[0].send(new RelayPacket(NetworkConstants.BROADCAST, kind(RelayKind.ROOM_STATE, 1)));
            party[1].send(new RelayPacket(NetworkConstants.BROADCAST, kind(RelayKind.ROOM_STATE, 2)));

            Assertions.assertEquals(1, party[1].receiveRelays().size());
            Assertions.assertEquals(0, stats(party[0]).getDrops(DropReason.AUTHORITY));
            Assertions.assertEquals(1, stats(party[1]).getDrops(DropReason.AUTHORITY));
            Assertions.assertEquals(1, party[0].receiveRelays().size());
        }

        @Test
        @DisplayName("Frames in and out are counted until the statistics take them")
        public void testCounters() {
            Client[] party = pair();

            party[0].send(new RelayPacket(NetworkConstants.BROADCAST, kind(RelayKind.OBJECT, 1)));
            party[1].receiveRelays();

            Assertions.assertEquals(1, stats(party[0]).getFramesIn());
            Assertions.assertEquals(1, stats(party[1]).getFramesOut());

            RelayStats.Counts counts = stats(party[0]).take();

            Assertions.assertEquals(2, counts.bytesIn());
            Assertions.assertEquals(0, stats(party[0]).getFramesIn());
        }
    }

    @Nested
    @DisplayName("Back Pressure Tests")
    class BackPressureTests {

        @Test
        @DisplayName("A receiver that stops reading gets the newest movement, and every event in its sender's order")
        public void testHeld() {
            Client[] party = pair();

            setWritable(party[1], false);

            party[0].send(new RelayPacket(NetworkConstants.BROADCAST, movement(0, 1)));
            party[0].send(new RelayPacket(NetworkConstants.BROADCAST, movement(0, 2)));
            party[0].send(new RelayPacket(NetworkConstants.BROADCAST, room(RoomChannel.UNIT_MESSAGE, 3)));
            party[0].send(new RelayPacket(NetworkConstants.BROADCAST, movement(0, 4)));
            party[0].send(new RelayPacket(NetworkConstants.BROADCAST, movement(1, 5)));
            party[0].send(new RelayPacket(NetworkConstants.BROADCAST, movement(0, 6)));

            // The event goes out at once, after the movement it followed.
            List<byte[]> early = party[1].receiveRelays();

            Assertions.assertEquals(List.of(2, 3), early.stream().map(payload -> (int) payload[4]).toList());

            setWritable(party[1], true);

            // Then the newest movement of each player, in the order last replaced.
            List<byte[]> late = party[1].receiveRelays();

            Assertions.assertEquals(List.of(5, 6), late.stream().map(payload -> (int) payload[4]).toList());
            Assertions.assertEquals(2, stats(party[1]).getDrops(DropReason.REPLACED));
        }

        @Test
        @DisplayName("One sender's event does not release another sender's held movement")
        public void testSenders() {
            Client host = connect("Ratchet");
            Client first = connect("Clank");
            Client second = connect("Qwark");
            String code = host.create();

            first.join(code, 2);
            second.join(code, 3);
            host.receiveParty(Opcodes.Party.JOINED);
            host.receiveParty(Opcodes.Party.JOINED);
            first.receiveParty(Opcodes.Party.JOINED);

            setWritable(host, false);

            first.send(new RelayPacket(NetworkConstants.BROADCAST, movement(0, 1)));
            second.send(new RelayPacket(NetworkConstants.BROADCAST, room(RoomChannel.UNIT_MESSAGE, 2)));

            Assertions.assertEquals(List.of(2), host.receiveRelays().stream().map(payload -> (int) payload[4]).toList());

            setWritable(host, true);

            Assertions.assertEquals(List.of(1), host.receiveRelays().stream().map(payload -> (int) payload[4]).toList());
        }

        @Test
        @DisplayName("A member that reads keeps getting every frame")
        public void testWritable() {
            Client[] party = pair();

            for (int i = 0; i < 5; i++) party[0].send(new RelayPacket(NetworkConstants.BROADCAST, movement(0, i)));

            Assertions.assertEquals(5, party[1].receiveRelays().size());
            Assertions.assertEquals(0, stats(party[1]).getDrops(DropReason.REPLACED));
        }
    }
}
