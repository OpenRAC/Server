package com.openrac.hub.net.packets.in;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.out.HubPacket;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.hub.HubFlow;
import com.openrac.hub.Peer;

/**
 * Says hello as a client, and tries what only game servers may do.
 */

public class IncomingHelloPacketTests extends HubFlow {

    @Nested
    @DisplayName("Greeting Tests")
    class GreetingTests {

        @Test
        @DisplayName("A client is told the hub lists and streams servers")
        public void testFeatures() {
            int features = connect().hello("Ratchet");

            Assertions.assertEquals(CapabilityConstants.FEATURE_REGIONS | CapabilityConstants.FEATURE_SERVERS, features);
        }

        @Test
        @DisplayName("Clients cannot speak for servers, nor ask the hub for parties")
        public void testGuestLimits() {
            Peer spoof = connectGuest("Ratchet");

            spoof.send(new HubPacket(5, 1));

            Assertions.assertFalse(spoof.channel.isOpen());

            Peer party = connectGuest("Clank");

            party.send(new PartyPacket(Opcodes.Party.CREATE));

            Assertions.assertFalse(party.channel.isOpen());
        }
    }
}
