package com.openrac.server;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.AccountPacket;
import com.openrac.common.net.packets.out.ServersPacket;
import com.openrac.hub.system.constants.AuthConstants;
import com.openrac.server.controllers.HubController;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.system.constants.ConnectionConstants;
import com.openrac.server.system.constants.RegionConstants;

/**
 * Checks a game server's link to the hub end to end: registration, heartbeats, closing, and a hub
 * login proven at the game server.
 */

@DisplayName("Network Flow Tests")
class NetworkFlowTests extends LinkedServerTestCase {
    /**
     * Says hello to the hub, waits for the game server's listing, then watches the server list.
     * @param watcher A new connection to the hub.
     * @return The ADDED payload of the game server, after its opcode.
     * @throws InterruptedException If the wait is interrupted.
     */

    private static InputBuffer watch(SocketClient watcher) throws InterruptedException {
        watcher.hello("Clank");
        awaitListed(watcher);
        watcher.send(new ServersPacket(FAMILY));

        InputBuffer added = watcher.receive(Packets.SERVERS);

        Assertions.assertEquals(Opcodes.Servers.ADDED, Opcodes.Servers.get(added.readUnsignedByte()));

        return added;
    }

    /**
     * Logs in to an existing legacy account at the hub.
     * @param client A client that said hello to the hub.
     * @param name The account name.
     * @param password The password.
     * @return The LOGGED_IN payload after its opcode.
     */

    private static InputBuffer login(SocketClient client, String name, String password) {
        client.send(new AccountPacket(name, password));

        InputBuffer payload = client.receive(Packets.ACCOUNT);

        Assertions.assertEquals(Opcodes.Account.LOGGED_IN, Opcodes.Account.get(payload.readUnsignedByte()));

        return payload;
    }

    @Nested
    @DisplayName("Link Tests")
    class LinkTests {
        @Test
        @DisplayName("A game server registers with the hub and is listed under its region")
        void testRegistered() throws InterruptedException {
            SocketClient player = connect(hubPort);

            player.hello("Ratchet");

            InputBuffer regions = awaitListed(player);

            Assertions.assertEquals(RegionConstants.REGION.name(), regions.readString());
            Assertions.assertEquals("", regions.readString());
            Assertions.assertEquals(ConnectionConstants.PORT, regions.readInt());
            Assertions.assertEquals(SessionController.getCount(), regions.readInt());
        }

        @Test
        @DisplayName("The heartbeat carries the game server's player count to the hub's watchers")
        void testHeartbeat() throws InterruptedException {
            SocketClient watcher = connect(hubPort);
            InputBuffer added = watch(watcher);
            int serverId = added.readInt();

            added.readString();
            added.readString();
            added.readString();
            added.readInt();

            int players = added.readInt();

            connect(gamePort).hello("Ratchet");

            InputBuffer changed = watcher.receive(Packets.SERVERS);

            Assertions.assertEquals(Opcodes.Servers.CHANGED, Opcodes.Servers.get(changed.readUnsignedByte()));
            Assertions.assertEquals(serverId, changed.readInt());
            Assertions.assertEquals(players + 1, changed.readInt());
        }

        @Test
        @DisplayName("A closing game server leaves the hub's list at once")
        void testClosing() throws InterruptedException {
            SocketClient watcher = connect(hubPort);
            int serverId = watch(watcher).readInt();

            HubController.stop();

            InputBuffer removed = watcher.receive(Packets.SERVERS);

            Assertions.assertEquals(Opcodes.Servers.REMOVED, Opcodes.Servers.get(removed.readUnsignedByte()));
            Assertions.assertEquals(serverId, removed.readInt());
        }
    }

    @Nested
    @DisplayName("Account Tests")
    class AccountTests {
        /**
         * Logs in over TLS, as accounts need.
         * @throws Exception When a certificate cannot be read.
         */

        @BeforeEach
        void setup() throws Exception {
            trustListeners();
        }

        @Test
        @DisplayName("A hub login is proven at the game server through the server's link")
        void testToken() throws InterruptedException {
            String name = legacyName;
            SocketClient atHub = connect(hubPort);

            atHub.hello(name);
            awaitListed(atHub);

            InputBuffer loggedIn = login(atHub, name, "lombax");
            long accountId = loggedIn.readLong();

            loggedIn.readString();

            String token = loggedIn.readString();
            SocketClient atServer = connect(gamePort);

            atServer.hello(name);
            atServer.send(new AccountPacket(Opcodes.Account.TOKEN, token));

            InputBuffer proven = atServer.receive(Packets.ACCOUNT);

            Assertions.assertEquals(Opcodes.Account.LOGGED_IN, Opcodes.Account.get(proven.readUnsignedByte()));
            Assertions.assertEquals(accountId, proven.readLong());
            Assertions.assertEquals(name, proven.readString());
        }

        @Test
        @DisplayName("A token the hub never handed out is refused at the game server")
        void testUnknownToken() throws InterruptedException {
            SocketClient atHub = connect(hubPort);

            atHub.hello("Qwark");
            awaitListed(atHub);

            SocketClient atServer = connect(gamePort);

            atServer.hello("Qwark");
            atServer.send(new AccountPacket(Opcodes.Account.TOKEN, "not-a-token"));

            Assertions.assertEquals(Opcodes.Error.SESSION_INVALID, atServer.receiveError());
        }

        @Test
        @DisplayName("An address past its wrong passwords is told to try later, even with the right one")
        void testLoginFailures() {
            String name = legacyName;
            SocketClient owner = connect(hubPort);

            owner.hello(name);
            login(owner, name, "lombax");

            SocketClient guesser = connect(hubPort);

            guesser.hello("Nefarious");

            for (int i = 0; i < AuthConstants.LOGIN_FAILURES; i++) {
                guesser.send(new AccountPacket(name, "guess" + i));
                Assertions.assertEquals(Opcodes.Error.WRONG_PASSWORD, guesser.receiveError());
            }

            guesser.send(new AccountPacket(name, "lombax"));

            Assertions.assertEquals(Opcodes.Error.TRY_LATER, guesser.receiveError());
        }
    }
}
