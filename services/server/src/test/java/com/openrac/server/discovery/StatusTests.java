package com.openrac.server.discovery;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.net.EmbeddedPeer;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.out.HelloPacket;
import com.openrac.net.tls.ServerTls;
import com.openrac.server.SessionRegistry;
import com.openrac.server.hub.Mode;
import com.openrac.server.net.ServerChannelInitializer;

import java.nio.file.Path;
import java.util.List;

/**
 * Discovery has no dependency on a hub, account, party or UDP socket.
 */

class StatusTests {
    @Test
    void independentModesSkipRegistration() {
        Assertions.assertFalse(Mode.get("Standalone").registers());
        Assertions.assertFalse(Mode.get(" private ").registers());
        Assertions.assertTrue(Mode.ALL.registers());
        Assertions.assertTrue(Mode.REGION.registers());
    }

    @Test
    void hiddenStatusNeverAdvertisesPeers() {
        Status.Settings settings = new Status.Settings(true, true, "Play fair.", "No chat logs.", List.of("other.test:7770"));
        Assertions.assertEquals("bf3359918ac1a99b8288b9e70ebc167632138cfb343b161d7291ee4d31406cc1", settings.policy());
        InputBuffer reply = new InputBuffer(settings.snapshot(12).toByteArray());
        Assertions.assertEquals(16, reply.readUnsignedByte());
        Assertions.assertEquals(1, reply.readUnsignedByte());
        Assertions.assertEquals(3, reply.readUnsignedByte());
        Assertions.assertEquals(12, reply.readInt());
        reply.readString();
        reply.readString();
        Assertions.assertEquals("Play fair.", reply.readString());
        Assertions.assertEquals("No chat logs.", reply.readString());
        Assertions.assertEquals(0, reply.readUnsignedByte());
        Assertions.assertEquals(0, reply.size());
    }

    @Test
    void metadataIsBounded() {
        Assertions.assertEquals(List.of("[::1]:7770", "server.test:80"), Status.recommendations("[::1]:7770, server.test:80,server.test:80"));
        for (String bad : List.of("host", "host:0", "host:99999", "a@b:1", "a:1/path", "a:1,b:1,c:1,d:1,e:1,f:1,g:1,h:1,i:1"))
            Assertions.assertThrows(IllegalArgumentException.class, () -> Status.recommendations(bad));
        for (String bad : List.of("", "a\nb", "é".repeat(513)))
            Assertions.assertThrows(IllegalArgumentException.class, () -> new Status.Settings(false, false, bad, "Privacy", List.of()));
    }

    @Test
    void policyTrailerRequiresTheClientBit() {
        for (int features : List.of(30, 30 | NetworkConstants.CLIENT_POLICY)) {
            EmbeddedPeer peer = new EmbeddedPeer(new ServerChannelInitializer());

            try {
                peer.send(new HelloPacket("rac3-online-1", "Player", features));
                peer.receive(Packets.HELLO);
                InputBuffer offer = peer.receive(Packets.UDP);

                offer.readLong();
                offer.readInt();
                offer.readUnsignedByte();
                offer.readLong();
                if (features == 62) Assertions.assertEquals(Status.settings().policy(), offer.readString());
                Assertions.assertEquals(0, offer.size());
            } finally {
                peer.channel.finishAndReleaseAll();
            }
        }
    }

    @Test
    void plaintextCannotProbe() {
        EmbeddedChannel server = new EmbeddedChannel();
        new ServerChannelInitializer().initPipeline(server.pipeline());
        server.writeInbound(Unpooled.wrappedBuffer(new byte[]{0, 0, 0, 2, 16, 1}));
        Assertions.assertFalse(server.isOpen());
        Assertions.assertNull(server.readOutbound());
        server.finishAndReleaseAll();
    }

    private static void transfer(EmbeddedChannel from, EmbeddedChannel to) {
        ByteBuf bytes;
        while ((bytes = from.readOutbound()) != null) to.writeInbound(bytes);
    }

    @Test
    void tlsProbeDoesNotAllocateASession(@TempDir Path data) {
        ServerTls tls = ServerTls.load(data);
        EmbeddedChannel server = new EmbeddedChannel(tls.secure(new ChannelInitializer<Channel>() {
            /** Install the real codec on a socket-free channel. */
            @Override
            protected void initChannel(Channel channel) {
                new ServerChannelInitializer().initPipeline(channel.pipeline());
            }
        }, false));
        EmbeddedChannel client = new EmbeddedChannel(ServerTls.hubClient(tls).newHandler(server.alloc(), "localhost", 7770));
        int before = SessionRegistry.getCount();

        try {
            transfer(client, server);
            transfer(server, client);
            transfer(client, server);
            client.writeOutbound(Unpooled.wrappedBuffer(new byte[]{0, 0, 0, 2, 16, 1}));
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
            Assertions.assertEquals(1, frame.readUnsignedByte());
            frame.readUnsignedByte();
            Assertions.assertEquals(before, frame.readInt());
            frame.release();
            Assertions.assertEquals(before, SessionRegistry.getCount());
        } finally {
            client.finishAndReleaseAll();
            server.finishAndReleaseAll();
        }
    }
}
