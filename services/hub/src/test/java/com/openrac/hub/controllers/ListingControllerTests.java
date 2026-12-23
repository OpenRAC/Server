package com.openrac.hub.controllers;

import io.netty.channel.DefaultChannelId;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.servers.ServerDetails;
import com.openrac.common.net.packets.out.RegionsPacket;
import com.openrac.common.net.packets.out.RegisterPacket;
import com.openrac.common.net.packets.out.ServersPacket;
import com.openrac.hub.HubFlow;
import com.openrac.hub.Peer;
import com.openrac.hub.model.GameServer;

import java.nio.BufferUnderflowException;
import java.util.List;

/**
 * Reads and watches the list of servers, as clients do.
 */

public class ListingControllerTests extends HubFlow {

    @Nested
    @DisplayName("Region Tests")
    class RegionTests {

        @Test
        @DisplayName("The region list carries each server's code, then every server's name")
        public void testListing() {
            connect().register("US", 7800);

            Peer unnamed = connect();

            unnamed.send(new RegisterPacket("", "GB", "", 7801, 0, ""));
            unnamed.receiveHub(Opcodes.Hub.REGISTERED);

            Peer player = connectGuest("Clank");

            player.send(new RegionsPacket(FAMILY));

            InputBuffer payload = player.receive(Packets.REGIONS);

            Assertions.assertEquals(2, payload.readUnsignedByte());

            for (String code : List.of("US", "GB")) {
                Assertions.assertEquals(code, payload.readString());
                Assertions.assertEquals("", payload.readString());
                payload.readInt();
                payload.readInt();
            }

            Assertions.assertEquals("US box", payload.readString());
            Assertions.assertEquals("", payload.readString());
            Assertions.assertEquals(0, payload.size());
        }
    }

    @Nested
    @DisplayName("Watch Tests")
    class WatchTests {

        @Test
        @DisplayName("A watcher gets every server, then each new one")
        public void testWatch() {
            connect().register("US", 7800);

            Peer watcher = connectGuest("Clank");

            watcher.send(new ServersPacket(FAMILY));

            InputBuffer added = watcher.receiveServers(Opcodes.Servers.ADDED);

            added.readInt();
            Assertions.assertEquals("US", added.readString());
            Assertions.assertEquals("US box", added.readString());
            Assertions.assertEquals("", added.readString());
            Assertions.assertEquals(7800, added.readInt());

            connect().register("CA", 7801);

            InputBuffer next = watcher.receiveServers(Opcodes.Servers.ADDED);

            next.readInt();
            Assertions.assertEquals("CA", next.readString());
        }

        @Test
        @DisplayName("Both watches see the same counts, and only the extended one the details")
        public void testExtendedWatch() {
            EmbeddedChannel link = new EmbeddedChannel(DefaultChannelId.newInstance());
            EmbeddedChannel legacy = new EmbeddedChannel(DefaultChannelId.newInstance());
            EmbeddedChannel browser = new EmbeddedChannel(DefaultChannelId.newInstance());
            GameServer game = ServerController.add(link, "EU", "Home", "host", 7770, 4, 100);

            try {
                ListingController.watch(legacy, false);
                ListingController.watch(browser, true);
                legacy.outboundMessages().clear();
                browser.outboundMessages().clear();

                ServerDetails sample = new ServerDetails("All welcome", 150, 7, 5, 2);

                ServerController.updateStatus(game, 9, 3, 200, sample);

                Assertions.assertEquals(0, readChange(legacy, game).size());
                Assertions.assertEquals(sample, ServerDetails.read(readChange(browser, game)));

                ServerController.updateStatus(game, 9, 3, 300, sample);

                Assertions.assertNull(browser.readOutbound());

                ServerController.updateStatus(game, 9, 3, 400, new ServerDetails("All welcome", 150, 7, 5, 1));

                Assertions.assertEquals(1, ServerDetails.read(readChange(browser, game)).admins());
                Assertions.assertNull(legacy.readOutbound());
                Assertions.assertThrows(BufferUnderflowException.class, () -> ServerDetails.read(new InputBuffer(new byte[] {0, 4, 0})));
            } finally {
                ServerController.remove(game);
                link.finishAndReleaseAll();
                legacy.finishAndReleaseAll();
                browser.finishAndReleaseAll();
            }
        }

        /**
         * Reads a CHANGED message with nine players in three parties.
         * @param channel The watching connection.
         * @param game The server it is about.
         * @return What follows the counts.
         */

        private InputBuffer readChange(EmbeddedChannel channel, GameServer game) {
            OutgoingPacket packet = channel.readOutbound();
            InputBuffer payload = new InputBuffer(packet.toByteArray());

            Assertions.assertEquals(Packets.SERVERS.ordinal(), payload.readUnsignedByte());
            Assertions.assertEquals(Opcodes.Servers.CHANGED.ordinal(), payload.readUnsignedByte());
            Assertions.assertEquals(game.getId(), payload.readInt());
            Assertions.assertEquals(9, payload.readInt());
            Assertions.assertEquals(3, payload.readInt());

            return payload;
        }
    }
}
