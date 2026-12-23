package com.openrac.server.net.packets.game.in;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.servers.ServerDetails;
import com.openrac.common.net.tls.ServerTls;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.net.discovery.ServerListing;
import com.openrac.server.net.netty.GameChannelInitializer;

import java.nio.file.Path;

/**
 * Discovery has no dependency on a hub, account, party or UDP socket.
 */

@DisplayName("Status packet")
class IncomingStatusPacketTests {
    @Test
    @DisplayName("A plaintext connection cannot probe")
    void testPlaintext() {
        EmbeddedChannel server = new EmbeddedChannel();
        new GameChannelInitializer().initPipeline(server.pipeline());
        server.writeInbound(Unpooled.wrappedBuffer(new byte[]{0, 0, 0, 2, 16, 1}));
        Assertions.assertFalse(server.isOpen());
        Assertions.assertNull(server.readOutbound());
        server.finishAndReleaseAll();
    }

    @ParameterizedTest
    @CsvSource({"1", "2"})
    @DisplayName("A TLS probe does not allocate a session")
    void testTls(int version, @TempDir Path data) {
        ServerTls tls = ServerTls.load(data);
        EmbeddedChannel server = new EmbeddedChannel(tls.secure(new ChannelInitializer<Channel>() {
            /**
             * Installs the real codec on a socket-free channel.
             * @param channel The embedded channel.
             */

            @Override
            protected void initChannel(Channel channel) {
                new GameChannelInitializer().initPipeline(channel.pipeline());
            }
        }, false));
        EmbeddedChannel client = new EmbeddedChannel(ServerTls.hubClient(tls).newHandler(server.alloc(), "localhost", 7770));
        int before = SessionController.getCount();

        try {
            transfer(client, server);
            transfer(server, client);
            transfer(client, server);
            client.writeOutbound(Unpooled.wrappedBuffer(new byte[]{0, 0, 0, 2, 16, (byte)version}));
            transfer(client, server);
            transfer(server, client);

            ByteBuf frame = Unpooled.buffer();
            ByteBuf part;
            while ((part = client.readInbound()) != null) {
                frame.writeBytes(part);
                part.release();
            }
            Assertions.assertEquals(frame.readableBytes() - 4, frame.readInt());
            Assertions.assertEquals(16, frame.readUnsignedByte());
            Assertions.assertEquals(version, frame.readUnsignedByte());
            if (version == 1) {
                frame.readUnsignedByte();
                Assertions.assertEquals(before, frame.readInt());
            } else {
                byte[] bytes = new byte[frame.readableBytes()];
                frame.readBytes(bytes);
                InputBuffer info = new InputBuffer(bytes);
                info.readString();
                Assertions.assertFalse(info.readString().isBlank());
                Assertions.assertEquals(before, info.readInt());
                Assertions.assertEquals(0, info.readInt());
                Assertions.assertEquals(ServerListing.createDetails(), ServerDetails.read(info));
            }
            frame.release();
            Assertions.assertEquals(before, SessionController.getCount());
        } finally {
            client.finishAndReleaseAll();
            server.finishAndReleaseAll();
        }
    }

    /**
     * Moves every pending outbound buffer from one channel to the other.
     * @param from Channel to drain.
     * @param to Channel to feed.
     */

    private static void transfer(EmbeddedChannel from, EmbeddedChannel to) {
        ByteBuf bytes;
        while ((bytes = from.readOutbound()) != null) to.writeInbound(bytes);
    }
}
