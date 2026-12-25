package com.openrac.server.controllers;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.MapsPacket;
import com.openrac.common.net.packets.out.TimePacket;
import com.openrac.common.net.packets.values.MapRefusal;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.utils.auth.ServerKeys;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.server.Client;
import com.openrac.server.MapTestCase;
import com.openrac.server.game.maps.CustomMap;
import com.openrac.server.game.maps.DownloadBudget;
import com.openrac.server.game.maps.MapFiles;
import com.openrac.server.system.constants.ConnectionConstants;
import com.openrac.server.system.constants.MapConstants;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Downloads maps through the server's own pipeline, as players and as strangers.
 */

@DisplayName("Download Controller Tests")
class DownloadControllerTests extends MapTestCase {
    private Client player;
    private byte[] ticket;

    /**
     * Logs a player in on a server with maps. The key makes the test's connections count as TLS.
     * @throws Exception If no key can be made.
     */

    @BeforeEach
    void setup() throws Exception {
        ServerKeys.install(TestKeys.create());
        publish(docks);
        player = connectExtended("Ratchet", CapabilityConstants.EXT_MAPS);
        ticket = readOffer(player, docks);
    }

    /**
     * Takes the key away again.
     */

    @AfterEach
    void removeKey() {
        ServerKeys.install(null);
    }

    /**
     * Asks for a file on a new connection.
     * @param ticket The ticket.
     * @param digest The file's SHA-256.
     * @param offset The first byte wanted.
     * @return The connection.
     */

    private Client get(byte[] ticket, byte[] digest, int offset) {
        Client client = open();

        // Only a whole buffer of time shows how the shared rate works.
        client.channel.freezeTime();
        client.send(createGet(ticket, digest, offset));

        return client;
    }

    /**
     * @param ticket The ticket.
     * @param digest The file's SHA-256.
     * @param offset The first byte wanted.
     * @return The request.
     */

    private static MapsPacket createGet(byte[] ticket, byte[] digest, int offset) {
        MapsPacket packet = new MapsPacket(Opcodes.Maps.GET);

        packet.writeBytes(ticket);
        packet.writeBytes(digest);
        packet.writeInt(offset);

        return packet;
    }

    /**
     * Reads a file to its end.
     * @param client The download's connection.
     * @param offset Where it started.
     * @return The bytes.
     */

    private static byte[] read(Client client, int offset) {
        ByteArrayOutputStream file = new ByteArrayOutputStream();

        // The shared rate may hold a piece back for a moment.
        for (int i = 0; i < 100 && (client.channel.isOpen() || !client.channel.outboundMessages().isEmpty()); i++) {
            while (!client.channel.outboundMessages().isEmpty()) {
                InputBuffer data = receiveMaps(client, Opcodes.Maps.DATA);

                Assertions.assertEquals(offset + file.size(), data.readInt());
                Assertions.assertTrue(data.size() >= 1 && data.size() <= 32_768);
                file.writeBytes(data.readRemainingBytes());
            }

            client.channel.advanceTimeBy(1, TimeUnit.SECONDS);
            client.channel.runScheduledPendingTasks();
        }

        return file.toByteArray();
    }

    /**
     * Checks that a download was refused and closed.
     * @param client The download's connection.
     * @param reason The reason expected.
     */

    private static void assertRefused(Client client, MapRefusal reason) {
        InputBuffer refusal = receiveMaps(client, Opcodes.Maps.REFUSED);

        Assertions.assertEquals(reason.ordinal(), refusal.readUnsignedByte());
        Assertions.assertEquals(0, refusal.size());
        client.assertSilent();
        Assertions.assertFalse(client.channel.isActive());
    }

    @Test
    @DisplayName("A player gets the whole file, and the connection closes")
    void testWholeFile() {
        Client download = get(ticket, docks.digest(), 0);

        Assertions.assertArrayEquals(docks.content(), read(download, 0));
        Assertions.assertFalse(download.channel.isActive());
        player.assertSilent();
        Assertions.assertTrue(player.channel.isActive());
    }

    @Test
    @DisplayName("A broken download goes on where it stopped")
    void testOffset() {
        int offset = 33_333;
        byte[] content = docks.content();

        Assertions.assertArrayEquals(Arrays.copyOfRange(content, offset, content.length), read(get(ticket, docks.digest(), offset), offset));
        Assertions.assertEquals(0, read(get(ticket, docks.digest(), content.length), content.length).length);
        assertRefused(get(ticket, docks.digest(), content.length + 1), MapRefusal.NO_SUCH_MAP);
        // The number is unsigned.
        assertRefused(get(ticket, docks.digest(), -1), MapRefusal.NO_SUCH_MAP);
    }

    @Test
    @DisplayName("Only a ticket of a player who is here opens a download")
    void testTicket() {
        assertRefused(get(new byte[16], docks.digest(), 0), MapRefusal.TICKET);

        for (int i = 0; i < ticket.length; i++) {
            byte[] wrong = ticket.clone();

            wrong[i] ^= 1;
            assertRefused(get(wrong, docks.digest(), 0), MapRefusal.TICKET);
        }

        player.channel.close();
        assertRefused(get(ticket, docks.digest(), 0), MapRefusal.TICKET);
    }

    @Test
    @DisplayName("Only files on offer can be named, and only by their hash")
    void testUnknownFile() {
        assertRefused(get(ticket, ruins.digest(), 0), MapRefusal.NO_SUCH_MAP);
        assertRefused(get(ticket, new byte[32], 0), MapRefusal.NO_SUCH_MAP);
        publish();
        assertRefused(get(ticket, docks.digest(), 0), MapRefusal.NO_SUCH_MAP);
    }

    @Test
    @DisplayName("Too many downloads at once are turned away, and a place that is free again is taken")
    void testBusy() {
        CustomMap large = MapFiles.createMap(20, 42, "Large", 8_000_000);
        List<Client> running = new ArrayList<>();

        publish(large);

        for (int i = 0; i < MapConstants.MAP_DOWNLOADS; i++) {
            Client other = connectExtended("Clank", CapabilityConstants.EXT_MAPS);

            running.add(get(readOffer(other, large), large.digest(), 0));
            Assertions.assertTrue(running.getLast().channel.isActive());
        }

        readOffer(player, large);
        assertRefused(get(ticket, large.digest(), 0), MapRefusal.BUSY);

        running.getFirst().channel.close();

        Client download = get(ticket, large.digest(), 0);

        Assertions.assertTrue(download.channel.isActive());
        for (Client client : running) client.channel.close();
        download.channel.close();
    }

    @Test
    @DisplayName("One player has one download, and the newer one wins")
    void testOnePerPlayer() {
        CustomMap large = MapFiles.createMap(20, 42, "Large", 8_000_000);

        publish(large);

        Client first = get(ticket, large.digest(), 0);
        Client second = get(ticket, large.digest(), 1_000);

        Assertions.assertFalse(first.channel.isActive());
        Assertions.assertTrue(second.channel.isActive());

        // A player who leaves takes its download along.
        player.channel.close();
        Assertions.assertFalse(second.channel.isActive());
    }

    @Test
    @DisplayName("A player who loads files in a loop has to wait")
    void testTooFast() {
        DownloadBudget budget = SessionController.get(player.id).getClient().getMaps().getBudget();

        while (budget.take(docks.getSize())) Assertions.assertTrue(player.channel.isActive());

        assertRefused(get(ticket, docks.digest(), 0), MapRefusal.TOO_FAST);
        // The end of the file costs next to nothing.
        Assertions.assertTrue(budget.covers(0));
    }

    @Test
    @DisplayName("What follows the request is ignored, even another one or a hello")
    void testLaterFrames() {
        CustomMap large = MapFiles.createMap(20, 42, "Large", 8_000_000);

        publish(large);

        Client download = get(ticket, large.digest(), 0);

        while (!download.channel.outboundMessages().isEmpty()) receiveMaps(download, Opcodes.Maps.DATA);

        download.send(createGet(ticket, large.digest(), 5));
        download.send(new TimePacket(1));
        download.send(createGet(new byte[16], large.digest(), 0));
        Assertions.assertTrue(download.channel.isActive());
        download.assertSilent();
    }

    @Test
    @DisplayName("Requests with a missing or a spare byte are not answered")
    void testMalformed() {
        for (int size : new int[] {0, 1, 51, 53, 200}) {
            Client client = open();
            MapsPacket packet = new MapsPacket(Opcodes.Maps.GET);

            packet.writeBytes(new byte[size]);
            client.send(packet);
            client.assertSilent();
            Assertions.assertFalse(client.channel.isActive());
        }
    }

    @Test
    @DisplayName("A file never goes over the game's own link or a link without TLS")
    void testWrongLink() {
        player.send(createGet(ticket, docks.digest(), 0));
        player.assertSilent();
        Assertions.assertFalse(player.channel.isActive());

        ServerKeys.install(null);

        Client plain = open();

        plain.send(createGet(ticket, docks.digest(), 0));
        plain.assertSilent();
        Assertions.assertFalse(plain.channel.isActive());
    }

    @Test
    @DisplayName("The deadline for a hello spares a download that is still running")
    void testHelloDeadline() {
        CustomMap large = MapFiles.createMap(20, 42, "Large", 30_000_000);

        publish(large);

        Client silent = open();

        silent.channel.freezeTime();
        silent.channel.pipeline().fireChannelActive();

        Client download = open();

        download.channel.freezeTime();
        download.channel.pipeline().fireChannelActive();
        download.send(createGet(ticket, large.digest(), 0));

        for (Client client : List.of(silent, download)) {
            client.channel.advanceTimeBy(ConnectionConstants.HELLO_TIMEOUT_SECONDS + 1, TimeUnit.SECONDS);
            client.channel.runScheduledPendingTasks();
        }

        Assertions.assertFalse(silent.channel.isActive());
        Assertions.assertTrue(download.channel.isActive());
    }
}
