package com.openrac.server.game.party;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.server.Client;
import com.openrac.server.ClientTestCase;
import com.openrac.server.PartyRequests;

/**
 * Checks which clients can share a party, across releases of the game and of the relay protocol.
 */

@DisplayName("Admission Rules Tests")
class AdmissionRulesTests extends ClientTestCase {
    @Test
    @DisplayName("Another relay protocol is refused, and an older client is one")
    void testProtocol() {
        Client host = connectModern("Ratchet");
        String code = createRoom(host);
        Client other = connectModern("Clank", CapabilityConstants.CLIENT_SLOTS, PROTOCOL + 1, 8);
        Client old = connect("Qwark");

        other.send(PartyRequests.join(code, FAMILY));
        Assertions.assertEquals("protocol " + PROTOCOL, readError(other, Opcodes.Error.INCOMPATIBLE));

        old.send(PartyRequests.join(code, FAMILY));
        Assertions.assertEquals("protocol " + PROTOCOL, readError(old, Opcodes.Error.INCOMPATIBLE));
    }

    @Test
    @DisplayName("A game that shows fewer slots than the room is refused")
    void testWidth() {
        Client host = connectModern("Ratchet");
        String code = createRoom(host);
        Client narrow = connectModern("Clank", CapabilityConstants.CLIENT_SLOTS, PROTOCOL, 16);

        narrow.send(PartyRequests.join(code, FAMILY));
        Assertions.assertEquals("width " + WIDTH, readError(narrow, Opcodes.Error.INCOMPATIBLE));
    }

    @Test
    @DisplayName("Older clients still play together, as before")
    void testOlder() {
        Client host = connect("Ratchet");
        Client member = connect("Clank");

        member.join(host.create(), 2);
        host.receiveParty(Opcodes.Party.JOINED);
        host.assertSilent();
    }

    @Test
    @DisplayName("Older and newer Ratchet & Clank 1 clients still play together")
    void testOlderClients() {
        String older = connect("Ratchet").create();
        String newer = createRoom(connect("Clank"), "Veldin", RAC1);

        Client member = connect("Qwark");

        member.send(PartyRequests.join(older, RAC1));
        Assertions.assertEquals(older, member.receiveParty(Opcodes.Party.INFO).readString());

        connect("Angela").join(newer, 2);
    }
}
