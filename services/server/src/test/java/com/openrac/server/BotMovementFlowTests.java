package com.openrac.server;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Packets;
import com.openrac.server.game.relay.StateBundle;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;

/**
 * Plays a host whose console passes on the movement of its bots, with one player elsewhere.
 */

@DisplayName("Bot Movement Flow Tests")
class BotMovementFlowTests extends SecureTestCase {
    private static final int REPEATS = 5 | 0x8000;

    private SecurePeer host;
    private SecurePeer first;
    private SecurePeer second;
    private SecurePeer player;

    /**
     * Connects both consoles and the bots.
     */

    @BeforeEach
    void connect() {
        host = new SecurePeer(REPEATS);
        first = createBot();
        second = createBot();
        player = new SecurePeer(REPEATS);
    }

    /**
     * @return A bot of the host's console, which has no UDP of its own.
     */

    private SecurePeer createBot() {
        SecurePeer bot = new SecurePeer(REPEATS);

        bot.session.getClient().setOwner(host.session);

        return bot;
    }

    /**
     * Builds the body that carries one sample of each bot.
     * @param samples The samples, which name their bot where the server will name the sender.
     * @return The body.
     */

    private static byte[] pack(byte[]... samples) {
        ByteBuffer buffer = ByteBuffer.allocate(5 + samples.length * 54).putInt(0).put((byte) 255);

        for (byte[] sample : samples) {
            // Its target is everybody.
            buffer.putShort((short) sample.length).putInt(ByteBuffer.wrap(sample).getInt(8)).put(sample, 0, 8).putInt(0).put(sample, 12, sample.length - 12);
        }

        return buffer.array();
    }

    @Test
    @DisplayName("One stream moves every bot, reaches only other consoles and is confirmed at once")
    void testStream() throws Exception {
        int generation = start(host, first, second, player);

        host.bind(1);
        int echo = host.probe(1, 0);
        now += 500_000_000L;
        host.probe(2, echo);
        byte[] body = pack(createMovement(generation, 7, first.id), createMovement(generation, 9, second.id));
        host.send(host.seal(2, 3, body));

        Assertions.assertArrayEquals(createMovement(generation, 7, first.id), player.packet(Packets.RELAY_STATE));
        Assertions.assertArrayEquals(createMovement(generation, 9, second.id), player.packet(Packets.RELAY_STATE));

        for (SecurePeer near : List.of(host, first, second)) Assertions.assertNull(near.tcp.readOutbound());

        ByteBuffer acks = ByteBuffer.wrap(host.read(2));
        Assertions.assertEquals(5 + 2 * 12, acks.remaining());
        Assertions.assertEquals(0, acks.getInt());
        Assertions.assertEquals(2, acks.get());

        // The order of the bots is free.
        for (int i = 0; i < 2; i++) {
            int bot = acks.getInt();

            Assertions.assertEquals(generation, acks.getInt());
            Assertions.assertEquals(bot == first.id ? 7 : 9, acks.getInt());
        }

        // A repeat is confirmed again and goes nowhere, over either way.
        host.send(host.seal(2, 4, body));
        host.fallback(body);
        Assertions.assertEquals(5 + 2 * 12, host.read(2).length);
        Assertions.assertNull(player.tcp.readOutbound());
    }

    @Test
    @DisplayName("A player's movement goes to the owner of the bots, not to the bots")
    void testReceive() {
        int generation = start(host, first, second, player);

        player.fallback(createMovement(generation, 1, 0));
        Assertions.assertArrayEquals(createMovement(generation, 1, player.id), host.packet(Packets.RELAY_STATE));

        for (SecurePeer bot : List.of(first, second)) Assertions.assertNull(bot.tcp.readOutbound());
    }

    @Test
    @DisplayName("Nobody moves somebody else's bot, and half a body moves nobody")
    void testRefused() {
        int generation = start(host, first, second, player);
        byte[] body = pack(createMovement(generation, 1, first.id));

        player.fallback(body);
        host.fallback(pack(createMovement(generation, 1, player.id)));

        for (int length = 6; length < body.length; length++) Assertions.assertNull(StateBundle.readBots(Arrays.copyOf(body, length)));

        for (SecurePeer peer : List.of(host, first, second, player)) Assertions.assertNull(peer.tcp.readOutbound());
    }
}
