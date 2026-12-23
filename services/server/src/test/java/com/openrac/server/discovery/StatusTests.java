package com.openrac.server.discovery;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.openrac.hub.net.HubChannelInitializer;
import com.openrac.net.EmbeddedPeer;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.DiscRegion;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.ServerDetails;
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

@DisplayName("Status Tests")
class StatusTests {
    /**
     * Builds a game HELLO carrying a mod declaration.
     * @param flags Capability bits.
     * @return The packet.
     */

    private static HelloPacket hello(int flags) {
        HelloPacket packet = new HelloPacket("rac3-online-1", "Player", flags, 1, "12345678", DiscRegion.PAL, 16);
        packet.writeString("none");
        return packet;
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

    @Nested
    @DisplayName("Mode Tests")
    class ModeTests {

        @Test
        @DisplayName("Independent modes skip hub registration")
        public void testRegistration() {
            Assertions.assertFalse(Mode.get("Standalone").registers());
            Assertions.assertFalse(Mode.get(" private ").registers());
            Assertions.assertTrue(Mode.ALL.registers());
            Assertions.assertTrue(Mode.REGION.registers());
        }
    }

    @Nested
    @DisplayName("Settings Tests")
    class SettingsTests {

        @Test
        @DisplayName("A hidden server never advertises peers")
        public void testHidden() {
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
        @DisplayName("Rules, privacy and recommendations are bounded")
        public void testBounds() {
            Assertions.assertEquals(List.of("[::1]:7770", "server.test:80"), Status.recommendations("[::1]:7770, server.test:80,server.test:80"));
            for (String bad : List.of("host", "host:0", "host:99999", "a@b:1", "a:1/path", "a:1,b:1,c:1,d:1,e:1,f:1,g:1,h:1,i:1"))
                Assertions.assertThrows(IllegalArgumentException.class, () -> Status.recommendations(bad));
            for (String bad : List.of("", "a\nb", "é".repeat(513)))
                Assertions.assertThrows(IllegalArgumentException.class, () -> new Status.Settings(false, false, bad, "Privacy", List.of()));
        }
    }

    @Nested
    @DisplayName("Offer Tests")
    class OfferTests {

        @ParameterizedTest
        @CsvSource({"126, true, true", "62, true, false", "94, false, true", "30, false, false", "0, false, false"})
        @DisplayName("A game offer appends only the requested fields in wire order")
        public void testGameOffer(int flags, boolean policy, boolean chat) {
            EmbeddedPeer peer = new EmbeddedPeer(new ServerChannelInitializer());
            try {
                // Flag zero is a plain HELLO without extras.
                peer.send(flags == 0 ? new HelloPacket("1", "Player") : hello(flags));
                int id = peer.receive(Packets.HELLO).readInt();
                InputBuffer offer = peer.receive(Packets.UDP);

                offer.readLong();
                offer.readInt();
                offer.readUnsignedByte();
                offer.readLong();
                // The policy hash is offered only when requested.
                if (policy) Assertions.assertEquals(Status.settings().policy(), offer.readString());
                // The chat byte follows the policy hash.
                if (chat) Assertions.assertEquals(1, offer.readUnsignedByte());
                Assertions.assertEquals(0, offer.size());
                Assertions.assertEquals(chat, SessionRegistry.get(id).canChat());
                peer.assertSilent();
            } finally {
                peer.channel.finishAndReleaseAll();
            }
        }

        @Test
        @DisplayName("A hub offer ends at the resume token whatever extensions are requested")
        public void testHubOffer() {
            EmbeddedPeer peer = new EmbeddedPeer(new HubChannelInitializer());
            try {
                peer.send(hello(126));
                peer.receive(Packets.HELLO);
                InputBuffer offer = peer.receive(Packets.UDP);
                Assertions.assertEquals(0, offer.readLong());
                Assertions.assertEquals(0, offer.readInt());
                Assertions.assertNotEquals(0, offer.readUnsignedByte() & NetworkConstants.FEATURE_SERVERS);
                Assertions.assertEquals(0, offer.readLong());
                Assertions.assertEquals(0, offer.size());
            } finally {
                peer.channel.finishAndReleaseAll();
            }
        }
    }

    @Nested
    @DisplayName("Probe Tests")
    class ProbeTests {

        @Test
        @DisplayName("A plaintext connection cannot probe")
        public void testPlaintext() {
            EmbeddedChannel server = new EmbeddedChannel();
            new ServerChannelInitializer().initPipeline(server.pipeline());
            server.writeInbound(Unpooled.wrappedBuffer(new byte[]{0, 0, 0, 2, 16, 1}));
            Assertions.assertFalse(server.isOpen());
            Assertions.assertNull(server.readOutbound());
            server.finishAndReleaseAll();
        }

        @ParameterizedTest
        @CsvSource({"1", "2"})
        @DisplayName("A TLS probe does not allocate a session")
        public void testTls(int version, @TempDir Path data) {
            ServerTls tls = ServerTls.load(data);
            EmbeddedChannel server = new EmbeddedChannel(tls.secure(new ChannelInitializer<Channel>() {
                /**
                 * Installs the real codec on a socket-free channel.
                 * @param channel The embedded channel.
                 */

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
                    Assertions.assertEquals(Status.details(), ServerDetails.read(info));
                }
                frame.release();
                Assertions.assertEquals(before, SessionRegistry.getCount());
            } finally {
                client.finishAndReleaseAll();
                server.finishAndReleaseAll();
            }
        }
    }
}
