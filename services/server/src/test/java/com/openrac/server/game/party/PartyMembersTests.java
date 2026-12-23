package com.openrac.server.game.party;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.RoomConstants;
import com.openrac.server.Client;
import com.openrac.server.ClientTestCase;
import com.openrac.server.PartyRequests;

import java.util.List;
import java.util.Map;

/**
 * Checks which slot each member of a party holds, and when a leaver's slot is free again.
 */

@DisplayName("Party Members Tests")
class PartyMembersTests extends ClientTestCase {
    @Test
    @DisplayName("Members keep their slots, and a newcomer takes the lowest free one")
    void testSlots() {
        Client host = connect("Ratchet", CapabilityConstants.CLIENT_SLOTS);
        Client first = connect("Clank", CapabilityConstants.CLIENT_SLOTS);
        Client second = connect("Qwark", CapabilityConstants.CLIENT_SLOTS);

        host.send(PartyRequests.create("Room", "rac3-pal-1"));

        String code = host.receiveParty(Opcodes.Party.INFO).readString();

        Assertions.assertEquals(Map.of(host.id, 0), readSlots(host));

        for (Client joiner : List.of(first, second)) joiner.send(PartyRequests.join(code, "rac3-pal-1"));

        Assertions.assertEquals(1, readSlotsAfterJoin(first).get(first.id));
        Assertions.assertEquals(2, readSlotsAfterJoin(second).get(second.id));

        first.send(new PartyPacket(Opcodes.Party.LEAVE));

        Client third = connect("Skrunch", CapabilityConstants.CLIENT_SLOTS);
        third.send(PartyRequests.join(code, "rac3-pal-1"));

        Map<Integer, Integer> slots = readSlotsAfterJoin(third);

        Assertions.assertEquals(1, slots.get(third.id));
        Assertions.assertEquals(2, slots.get(second.id));
    }

    @Test
    @DisplayName("A leaver's slot stays retired while the match runs, and frees in staging")
    void testRetired() {
        Client host = connectModern("Ratchet");
        String code = createRoom(host);
        Client first = connectModern("Clank");
        Client second = connectModern("Qwark");

        joinRoom(first, code);
        readJoined(host);
        joinRoom(second, code);
        readJoined(host);
        readJoined(first);

        host.send(PartyRequests.state(MatchState.STARTED, RoomConstants.STATE_ADMITS_JOINS));
        first.send(new PartyPacket(Opcodes.Party.LEAVE));
        host.receiveParty(Opcodes.Party.LEFT);
        host.receiveParty(Opcodes.Party.SLOTS);

        Client third = connectModern("Skrunch");

        joinRoom(third, code);
        Assertions.assertEquals(3, readJoined(host)[1]);

        host.send(PartyRequests.state(MatchState.STAGING, 0));
        third.send(new PartyPacket(Opcodes.Party.LEAVE));
        host.receiveParty(Opcodes.Party.LEFT);
        host.receiveParty(Opcodes.Party.SLOTS);

        Client fourth = connectModern("Nefarious");

        joinRoom(fourth, code);
        Assertions.assertEquals(1, readJoined(host)[1]);
    }

    /**
     * Skips a joiner's INFO and reads the SLOTS that follows it.
     * @param joiner The client that joined.
     * @return Each member's slot by session id.
     */

    private Map<Integer, Integer> readSlotsAfterJoin(Client joiner) {
        joiner.receiveParty(Opcodes.Party.INFO);

        return readSlots(joiner);
    }
}
