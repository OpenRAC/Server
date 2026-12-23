package com.openrac.server.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.TimePacket;
import com.openrac.server.Client;
import com.openrac.server.ClientTestCase;

/**
 * Checks what the server answers about a session itself.
 */

@DisplayName("Session Controller Tests")
class SessionControllerTests extends ClientTestCase {
    @Test
    @DisplayName("A clock request is answered with its own time and the server's")
    void testTime() {
        Client client = connect("Ratchet");

        client.send(new TimePacket(77L));

        InputBuffer time = client.receive(Packets.TIME);

        Assertions.assertEquals(77L, time.readLong());
        Assertions.assertTrue(time.readLong() >= 0);
    }
}
