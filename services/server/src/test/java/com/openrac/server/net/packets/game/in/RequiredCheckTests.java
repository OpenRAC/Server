package com.openrac.server.net.packets.game.in;

import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutputBuffer;
import com.openrac.net.packets.out.ErrorPacket;
import com.openrac.server.Constants;
import com.openrac.server.net.Connection;

/** Admission before a session exists. */
@DisplayName("Required game data check")
class RequiredCheckTests {
    @Test
    @DisplayName("Current HELLO without check receives the reason before close")
    void refusal() {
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
        Assertions.assertArrayEquals(new ErrorPacket(Opcodes.Error.GAME_DATA, Constants.CHECK_REQUIRED).toByteArray(), error.toByteArray());
        Assertions.assertFalse(channel.isActive());
        channel.finishAndReleaseAll();
    }
}
