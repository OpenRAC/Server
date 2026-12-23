package com.openrac.server.controllers;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.netty.PacketChannelInitializer;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.net.packets.out.AccountPacket;
import com.openrac.common.net.packets.out.HubPacket;
import com.openrac.server.Client;
import com.openrac.server.net.netty.GameChannelInitializer;
import com.openrac.server.net.netty.HubLinkInitializer;

import java.util.ArrayList;
import java.util.List;

/**
 * Players proving their hub login to a game server, which asks the hub over its link.
 */

@DisplayName("Token Controller")
class TokenControllerTests {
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
    @DisplayName("A token the hub vouches for logs the player in at the server")
    public void testVerified() {
        Client link = connect(new HubLinkInitializer());

        HubController.attach(link.channel);
        link.receive(Packets.REGISTER);

        Client client = connect(new GameChannelInitializer());

        client.hello("Ratchet");
        client.send(new AccountPacket(Opcodes.Account.TOKEN, "token"));

        InputBuffer verify = link.receive(Packets.HUB);

        Assertions.assertEquals(Opcodes.Hub.VERIFY, Opcodes.Hub.get(verify.readUnsignedByte()));

        OutputBuffer answer = new OutputBuffer();

        answer.writeInt(verify.readInt());
        answer.writeLong(42L);
        answer.writeString("Ratchet");
        link.send(new HubPacket(Opcodes.Hub.VERIFIED, answer));

        InputBuffer loggedIn = client.receive(Packets.ACCOUNT);

        Assertions.assertEquals(Opcodes.Account.LOGGED_IN, Opcodes.Account.get(loggedIn.readUnsignedByte()));
        Assertions.assertEquals(42L, loggedIn.readLong());
    }

    @Test
    @DisplayName("Without a hub link a token is answered with try later")
    public void testNoHub() {
        Client client = connect(new GameChannelInitializer());

        client.hello("Ratchet");
        client.send(new AccountPacket(Opcodes.Account.TOKEN, "token"));

        Assertions.assertEquals(Opcodes.Error.TRY_LATER, client.receiveError());
    }
}
