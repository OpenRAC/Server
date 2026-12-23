package com.openrac.server.net.packets.game.in;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.server.Client;
import com.openrac.server.controllers.ChatTestCase;

import java.util.List;

/**
 * Checks which player cards the server reads, and what it answers a modded one.
 */

@DisplayName("Incoming Card Packet Tests")
class IncomingCardPacketTests extends ChatTestCase {
    @Test
    @DisplayName("Public and hidden cards declaring mods get a clear refusal before publication")
    void testModdedCard() {
        for (String mods : List.of("", "NONE", "example", "x".repeat(512))) {
            for (int visibility = 0; visibility < 2; ++visibility) {
                Client client = connectChat();
                client.send(createCard("OS", visibility, mods));
                InputBuffer reply = client.receive(Packets.ERROR);
                Assertions.assertEquals(Opcodes.Error.MODS.ordinal(), reply.readUnsignedByte());
                Assertions.assertEquals("Turn off mods to play online.", reply.readString());
                Assertions.assertEquals(0, reply.size());
                Assertions.assertFalse(client.channel.isActive());
            }
        }
    }

    @Test
    @DisplayName("An invalid card closes the connection")
    void testInvalidCards() {
        for (String label : List.of("", "line\nbreak", "ą", "12345678901234567")) {
            Client client = connectChat();
            client.send(createCard(label, 1));
            Assertions.assertFalse(client.channel.isActive());
        }
    }
}
