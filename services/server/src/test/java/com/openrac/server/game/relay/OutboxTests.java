package com.openrac.server.game.relay;

import io.netty.channel.embedded.EmbeddedChannel;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.relay.RoomChannel;
import com.openrac.common.net.packets.out.RelayPacket;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.server.Client;
import com.openrac.server.ClientTestCase;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.RelayConstants;

import java.util.List;
import java.util.stream.Stream;

/**
 * Checks what waits for a receiver that stopped reading, and what goes out at once.
 */

@DisplayName("Outbox Tests")
class OutboxTests extends ClientTestCase {
    @Test
    @DisplayName("A receiver that stops reading gets the latest movement, and every event in its sender's order")
    void testHeld() {
        Client[] party = connectPair();

        setWritable(party[1], false);

        party[0].send(new RelayPacket(NetworkConstants.BROADCAST, RelayPayloads.createMovement(0, 1)));
        party[0].send(new RelayPacket(NetworkConstants.BROADCAST, RelayPayloads.createMovement(0, 2)));
        party[0].send(new RelayPacket(NetworkConstants.BROADCAST, RelayPayloads.createRoom(RoomChannel.UNIT_MESSAGE, 3)));
        party[0].send(new RelayPacket(NetworkConstants.BROADCAST, RelayPayloads.createMovement(0, 4)));
        party[0].send(new RelayPacket(NetworkConstants.BROADCAST, RelayPayloads.createMovement(1, 5)));
        party[0].send(new RelayPacket(NetworkConstants.BROADCAST, RelayPayloads.createMovement(0, 6)));

        // The event goes out at once, after the movement it followed.
        List<byte[]> early = party[1].receiveRelays();

        Assertions.assertEquals(List.of(1, 2, 3), early.stream().map(payload -> (int) payload[4]).toList());

        setWritable(party[1], true);

        // Then what each player sent since, in the order it came.
        List<byte[]> late = party[1].receiveRelays();

        Assertions.assertEquals(List.of(4, 5, 6), late.stream().map(payload -> (int) payload[4]).toList());
        Assertions.assertEquals(0, SessionController.get(party[1].id).getRelay().getStats().getDrops(DropReason.REPLACED));
    }

    @Test
    @DisplayName("A long stall keeps the last sixteen samples of each player")
    void testHeldLimit() {
        Client[] party = connectPair();

        setWritable(party[1], false);
        party[0].send(new RelayPacket(NetworkConstants.BROADCAST, RelayPayloads.createMovement(1, 50)));

        for (int i = 0; i < 18; i++) party[0].send(new RelayPacket(NetworkConstants.BROADCAST, RelayPayloads.createMovement(0, i)));

        setWritable(party[1], true);

        List<byte[]> late = party[1].receiveRelays();

        Assertions.assertEquals(List.of(50, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17), late.stream().map(payload -> (int) payload[4]).toList());
        Assertions.assertEquals(2, SessionController.get(party[1].id).getRelay().getStats().getDrops(DropReason.REPLACED));
    }

    /**
     * Checks the global limit under balanced and uneven traffic.
     */

    @Nested
    @DisplayName("Shared allowance")
    class AllowanceTests {
        @Test
        @DisplayName("In a full room a long stall keeps only the newest samples of each player")
        void testHeldRoom() {
            EmbeddedChannel channel = new EmbeddedChannel();
            Session receiver = new Session(channel, "Ratchet", true, true, true);
            List<Session> senders = Stream.generate(() -> new Session(new EmbeddedChannel(), "Clank", true, true, true)).limit(23).toList();

            channel.unsafe().outboundBuffer().setUserDefinedWritability(1, false);

            // Two seconds of whole packets.
            for (int i = 0; i < 30; i++) for (Session sender : senders) receiver.getRelay().submit(new RelayFrame(sender, RelayPayloads.createMovement(0, i)));

            channel.unsafe().outboundBuffer().setUserDefinedWritability(1, true);
            receiver.getRelay().drain();
            channel.runPendingTasks();

            int kept = RelayConstants.HELD_SAMPLES / senders.size();

            Assertions.assertEquals(senders.size() * kept, channel.outboundMessages().size());
            Assertions.assertEquals(senders.size() * (30 - kept), receiver.getRelay().getStats().getDrops(DropReason.REPLACED));
        }

        @Test
        @DisplayName("Quiet senders still count towards the shared limit")
        void testUnevenRoom() {
            EmbeddedChannel channel = new EmbeddedChannel();
            Session receiver = new Session(channel, "Ratchet", true, true, true);
            int full = RelayConstants.HELD_SAMPLES / RelayConstants.MAX_HELD_SAMPLES;

            channel.unsafe().outboundBuffer().setUserDefinedWritability(1, false);

            // Each sender fills its share before the next one starts.
            for (int i = 0; i <= full; i++) {
                Session sender = new Session(new EmbeddedChannel(), "Clank", true, true, true);

                for (int j = 0; j < RelayConstants.MAX_HELD_SAMPLES; j++)
                    receiver.getRelay().submit(new RelayFrame(sender, RelayPayloads.createMovement(0, j)));
            }

            channel.unsafe().outboundBuffer().setUserDefinedWritability(1, true);
            receiver.getRelay().drain();
            channel.runPendingTasks();

            Assertions.assertEquals(RelayConstants.HELD_SAMPLES, channel.outboundMessages().size());
            long replaced = receiver.getRelay().getStats().getDrops(DropReason.REPLACED);
            Assertions.assertEquals((full + 1) * RelayConstants.MAX_HELD_SAMPLES, channel.outboundMessages().size() + replaced);
            channel.finishAndReleaseAll();
        }
    }

    @Test
    @DisplayName("One sender's event does not release another sender's held movement")
    void testSenders() {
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

        first.send(new RelayPacket(NetworkConstants.BROADCAST, RelayPayloads.createMovement(0, 1)));
        second.send(new RelayPacket(NetworkConstants.BROADCAST, RelayPayloads.createRoom(RoomChannel.UNIT_MESSAGE, 2)));

        Assertions.assertEquals(List.of(2), host.receiveRelays().stream().map(payload -> (int) payload[4]).toList());

        setWritable(host, true);

        Assertions.assertEquals(List.of(1), host.receiveRelays().stream().map(payload -> (int) payload[4]).toList());
    }

    @Test
    @DisplayName("A member that reads keeps getting every frame")
    void testWritable() {
        Client[] party = connectPair();

        for (int i = 0; i < 5; i++) party[0].send(new RelayPacket(NetworkConstants.BROADCAST, RelayPayloads.createMovement(0, i)));

        Assertions.assertEquals(5, party[1].receiveRelays().size());
        Assertions.assertEquals(0, SessionController.get(party[1].id).getRelay().getStats().getDrops(DropReason.REPLACED));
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
}
