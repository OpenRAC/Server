package com.openrac.server.controllers;

import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.net.packets.out.HelloPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.server.Client;
import com.openrac.server.ClientTestCase;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.game.in.IncomingHelloPacket;
import com.openrac.server.system.constants.IntegrityConstants;
import com.openrac.server.system.constants.SessionConstants;

/**
 * Checks what a HELLO has to say, and what the server answers.
 */

@DisplayName("Greeting Controller Tests")
class GreetingControllerTests extends ClientTestCase {
    @Test
    @DisplayName("Each hello gets its own session id")
    void testSessionIds() {
        Client first = connect("Ratchet");
        Client second = connect("Clank");

        Assertions.assertTrue(first.id > 0);
        Assertions.assertNotEquals(first.id, second.id);
    }

    @Test
    @DisplayName("A blank or overlong name closes the connection")
    void testInvalidNames() {
        for (String name : new String[] { "   ", "x".repeat(SessionConstants.MAX_NAME_LENGTH + 1) }) {
            Client client = open();
            client.send(new HelloPacket("0.1.0", name));

            Assertions.assertFalse(client.channel.isActive());
        }
    }

    @Test
    @DisplayName("A name with a control character closes the connection")
    void testControlName() {
        Client client = open();
        client.send(new HelloPacket("0.1.0", "Rat\nchet"));

        Assertions.assertFalse(client.channel.isActive());
    }

    @Test
    @DisplayName("The server says it takes a kick")
    void testKickFeature() {
        Assertions.assertEquals(CapabilityConstants.FEATURE_KICK, connect("Ratchet").features & CapabilityConstants.FEATURE_KICK);
    }

    @Test
    @DisplayName("The server says it takes adverts and relays")
    void testRoomFeatures() {
        int features = connect("Ratchet").features;

        Assertions.assertEquals(CapabilityConstants.FEATURE_ADVERT, features & CapabilityConstants.FEATURE_ADVERT);
        Assertions.assertEquals(CapabilityConstants.FEATURE_RELAY, features & CapabilityConstants.FEATURE_RELAY);
    }

    @Test
    @DisplayName("Says that it takes RESUME")
    void testResumeFeature() {
        Assertions.assertNotEquals(0, connectResuming("Ratchet").features & CapabilityConstants.FEATURE_RESUME);
    }

    @Test
    @DisplayName("Current HELLO without check receives the reason before close")
    void testRequiredCheck() {
        EmbeddedChannel channel = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
        Connection connection = new Connection(channel.pipeline().firstContext());
        OutputBuffer hello = new OutputBuffer();
        hello.writeString("1");
        hello.writeString("Player");
        hello.writeUnsignedByte(0);
        hello.writeShort((short) 1);
        new IncomingHelloPacket(true).handle(connection, new InputBuffer(hello.toByteArray()));
        Assertions.assertNull(connection.getSession());
        ErrorPacket error = channel.readOutbound();
        Assertions.assertArrayEquals(new ErrorPacket(Opcodes.Error.GAME_DATA, IntegrityConstants.CHECK_REQUIRED).toByteArray(), error.toByteArray());
        Assertions.assertFalse(channel.isActive());
        channel.finishAndReleaseAll();
    }
}
