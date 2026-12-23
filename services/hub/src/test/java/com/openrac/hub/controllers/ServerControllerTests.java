package com.openrac.hub.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.HubPacket;
import com.openrac.common.net.packets.out.RegisterPacket;
import com.openrac.common.net.packets.out.ServersPacket;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.utils.Clock;
import com.openrac.hub.HubFlow;
import com.openrac.hub.Peer;
import com.openrac.hub.system.constants.ServerConstants;

/**
 * Runs game servers against the hub: registering, reporting and leaving.
 */

public class ServerControllerTests extends HubFlow {

    @Nested
    @DisplayName("Registration Tests")
    class RegistrationTests {

        @Test
        @DisplayName("A registered server is listed while its connection lasts")
        public void testRegistered() {
            Peer server = connect();
            Peer player = connectGuest("Clank");

            server.register("US", 7800);

            Assertions.assertEquals(7800, readRegions(player).get("US"));

            server.channel.close();

            Assertions.assertNull(readRegions(player).get("US"));
        }

        @Test
        @DisplayName("A server is closed for a second registration or a bad port")
        public void testInvalid() {
            Peer twice = connect();

            twice.register("US", 7800);
            twice.send(new RegisterPacket("", "US", "", 7800, 0, "box"));

            Assertions.assertFalse(twice.channel.isOpen());

            Peer badPort = connect();

            badPort.send(new RegisterPacket("", "CA", "", 0, 0, "box"));

            Assertions.assertFalse(badPort.channel.isOpen());
        }

        @Test
        @DisplayName("A region must be a known code, in any case, and a name must fit the cap")
        public void testRegionCodes() {
            Peer unknown = connect();

            unknown.send(new RegisterPacket("", "Polaris", "", 7800, 0, "box"));

            Assertions.assertFalse(unknown.channel.isOpen());

            Peer longName = connect();

            longName.send(new RegisterPacket("", "US", "", 7800, 0, "x".repeat(NetworkConstants.MAX_SERVER_NAME_LENGTH + 1)));

            Assertions.assertFalse(longName.channel.isOpen());

            Peer lowerCase = connect();

            lowerCase.send(new RegisterPacket("", "de", "", 7802, 0, "x".repeat(NetworkConstants.MAX_SERVER_NAME_LENGTH)));
            lowerCase.receiveHub(Opcodes.Hub.REGISTERED);

            Assertions.assertEquals(7802, readRegions(connectGuest("Clank")).get("DE"));
        }
    }

    @Nested
    @DisplayName("Heartbeat Tests")
    class HeartbeatTests {

        @Test
        @DisplayName("Watchers hear a changed count and not an unchanged one")
        public void testChanged() {
            Peer server = connect();
            int id = server.register("US", 7800);
            Peer watcher = connectGuest("Clank");

            watcher.send(new ServersPacket(FAMILY));
            watcher.receiveServers(Opcodes.Servers.ADDED);

            server.send(new HubPacket(3, 1));

            InputBuffer changed = watcher.receiveServers(Opcodes.Servers.CHANGED);

            Assertions.assertEquals(id, changed.readInt());
            Assertions.assertEquals(3, changed.readInt());
            Assertions.assertEquals(1, changed.readInt());

            server.send(new HubPacket(3, 1));
            watcher.assertSilent();
        }

        @Test
        @DisplayName("A server that goes quiet is dropped and its watchers told")
        public void testSilence() {
            Peer server = connect();
            int id = server.register("US", 7800);
            Peer watcher = connectGuest("Clank");

            watcher.send(new ServersPacket(FAMILY));
            watcher.receiveServers(Opcodes.Servers.ADDED);

            // Still within the timeout, so it stays.
            ServerController.sweep(Clock.now() + ServerConstants.TIMEOUT_SECONDS * 1000L - 2000L);
            watcher.assertSilent();

            ServerController.sweep(Clock.now() + ServerConstants.TIMEOUT_SECONDS * 1000L + 1000L);

            Assertions.assertEquals(id, watcher.receiveServers(Opcodes.Servers.REMOVED).readInt());
            Assertions.assertFalse(server.channel.isOpen());
        }

        @Test
        @DisplayName("A closing server leaves the list at once")
        public void testClosing() {
            Peer server = connect();

            server.register("US", 7800);
            server.send(new HubPacket(Opcodes.Hub.CLOSING));

            Assertions.assertNull(readRegions(connectGuest("Clank")).get("US"));
        }
    }
}
