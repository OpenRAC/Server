package com.openrac.server.controllers;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.netty.PacketChannelInitializer;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.HelloPacket;
import com.openrac.common.net.packets.out.RegionsPacket;
import com.openrac.hub.net.netty.HubChannelInitializer;
import com.openrac.server.Client;
import com.openrac.server.net.netty.GameChannelInitializer;
import com.openrac.server.system.Mode;
import com.openrac.server.system.constants.ConnectionConstants;
import com.openrac.server.system.constants.RegionConstants;

import java.util.ArrayList;
import java.util.List;

/**
 * Where a game server registers, and what it tells the hub. The hub here runs on its real pipeline
 * in the same process, as "all" mode does.
 */

@DisplayName("Hub Controller")
class HubControllerTests {
    private final List<Client> clients = new ArrayList<>();

    /**
     * Closes every connection a test opened.
     */

    @AfterEach
    public void closeClients() {
        for (Client client : clients) client.channel.close();
    }

    /**
     * @param initializer The pipeline the connection runs.
     * @return A new connection on it.
     */

    private Client connect(PacketChannelInitializer initializer) {
        Client client = new Client(initializer);

        clients.add(client);

        return client;
    }

    @Test
    @DisplayName("A region registers with the public hub, all mode with its own")
    public void testAddresses() {
        Assertions.assertEquals("hub.openrac.dev:7177", HubController.getAddress(Mode.REGION));
        Assertions.assertEquals("127.0.0.1:7177", HubController.getAddress(Mode.ALL));
    }

    @Test
    @DisplayName("The process's own region is listed by its own hub at its game port")
    public void testOwnRegion() {
        Client link = connect(new HubChannelInitializer());
        Client player = connect(new HubChannelInitializer());

        link.send(HubController.createRegistration());
        link.receive(Packets.HUB);
        link.send(HubController.createStatus());

        player.send(new HelloPacket("0.1.0", "Ratchet"));
        player.receive(Packets.HELLO);
        player.receive(Packets.UDP);
        player.send(new RegionsPacket("rac3-pal-1"));

        InputBuffer regions = player.receive(Packets.REGIONS);

        Assertions.assertEquals(1, regions.readUnsignedByte());
        Assertions.assertEquals(RegionConstants.REGION.name(), regions.readString());
        Assertions.assertEquals("", regions.readString());
        Assertions.assertEquals(ConnectionConstants.PORT, regions.readInt());
    }

    @Test
    @DisplayName("A game server sends clients asking for regions to the hub")
    public void testNoRegionsHere() {
        Client client = connect(new GameChannelInitializer());

        client.hello("Ratchet");
        client.send(new RegionsPacket("rac3-pal-1"));

        Assertions.assertFalse(client.channel.isOpen());
    }
}
