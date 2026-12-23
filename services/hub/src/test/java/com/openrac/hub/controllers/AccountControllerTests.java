package com.openrac.hub.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.AccountPacket;
import com.openrac.common.net.packets.out.HubPacket;
import com.openrac.hub.HubFlow;
import com.openrac.hub.Peer;

/**
 * Logs clients in, and lets a game server check their tokens.
 */

public class AccountControllerTests extends HubFlow {

    @Nested
    @DisplayName("Account Tests")
    class AccountTests {

        @Test
        @DisplayName("A first login registers, a later one logs in in any case")
        public void testRegisterThenLogin() {
            InputBuffer first = login(connectGuest("Ratchet"), "Ratchet", "lombax");
            long id = first.readLong();

            Assertions.assertEquals("Ratchet", first.readString());
            Assertions.assertFalse(first.readString().isEmpty());
            Assertions.assertEquals(1, first.readUnsignedByte());

            InputBuffer again = login(connectGuest("Ratchet"), "RATCHET", "lombax");

            Assertions.assertEquals(id, again.readLong());
            Assertions.assertEquals("Ratchet", again.readString());
            again.readString();
            Assertions.assertEquals(0, again.readUnsignedByte());
        }

        @Test
        @DisplayName("A wrong password and a bad name are refused")
        public void testRefused() {
            login(connectGuest("Ratchet"), "Ratchet", "lombax");

            Peer thief = connectGuest("Nefarious");

            thief.send(new AccountPacket("Ratchet", "robots"));
            Assertions.assertEquals(Opcodes.Error.WRONG_PASSWORD, thief.receiveError());

            thief.send(new AccountPacket(" Ratchet", "lombax"));
            Assertions.assertEquals(Opcodes.Error.INVALID_ACCOUNT, thief.receiveError());

            thief.send(new AccountPacket("Qwark", "no"));
            Assertions.assertEquals(Opcodes.Error.INVALID_ACCOUNT, thief.receiveError());
        }

        @Test
        @DisplayName("A server learns whose token it is, until the player logs out")
        public void testVerify() {
            Peer player = connectGuest("Ratchet");
            InputBuffer loggedIn = login(player, "Ratchet", "lombax");
            long id = loggedIn.readLong();

            loggedIn.readString();

            String token = loggedIn.readString();
            Peer server = connect();

            server.register("US", 7800);
            server.send(new HubPacket(4, token));

            InputBuffer verified = server.receiveHub(Opcodes.Hub.VERIFIED);

            Assertions.assertEquals(4, verified.readInt());
            Assertions.assertEquals(id, verified.readLong());
            Assertions.assertEquals("Ratchet", verified.readString());

            player.send(new AccountPacket(Opcodes.Account.LOGOUT, token));
            server.send(new HubPacket(5, token));

            InputBuffer gone = server.receiveHub(Opcodes.Hub.VERIFIED);

            Assertions.assertEquals(5, gone.readInt());
            Assertions.assertEquals(0L, gone.readLong());
        }
    }
}
