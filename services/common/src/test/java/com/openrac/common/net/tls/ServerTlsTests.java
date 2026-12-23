package com.openrac.common.net.tls;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.ssl.SslHandler;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.TlsConstants;
import com.openrac.common.utils.auth.LoginProof;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.ServerKeys;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Signature;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Exercises detection with split records and the actual client and server engines.
 */

@DisplayName("TLS listeners")
public class ServerTlsTests {
    @TempDir
    Path data;

    /**
     * Moves encrypted bytes between two real Netty TLS pipelines.
     * @param from The sending peer.
     * @param to The receiving peer.
     */

    private static void transfer(EmbeddedChannel from, EmbeddedChannel to) {
        ByteBuf bytes;

        while ((bytes = from.readOutbound()) != null) to.writeInbound(bytes);
    }

    /**
     * A generated certificate names the loopback addresses, so a website on the same host can verify the name.
     */

    @Nested
    @DisplayName("Generated certificate")
    class CertificateTests {
        @Test
        @DisplayName("names localhost, 127.0.0.1 and ::1")
        void testNames() throws Exception {
            TlsCertificate files = TlsCertificate.load(data, "", "");
            java.util.Set<String> names = new java.util.HashSet<>();

            for (java.util.List<?> entry : TlsCertificate.getLeaf(files.chain()).getSubjectAlternativeNames()) names.add(entry.get(1).toString());

            Assertions.assertTrue(names.containsAll(java.util.List.of("localhost", "127.0.0.1", "0:0:0:0:0:0:0:1")), names.toString());
        }
    }

    /**
     * Each peer has to negotiate before its first application byte.
     */

    @Nested
    @DisplayName("Transport")
    class TransportTests {
        /**
         * Checks that even a one-byte first read commits to TLS.
         */

        @Test
        @DisplayName("TLS 1.3 decrypts a frame after a split ClientHello")
        void testConnect() {
            ServerTls tls = ServerTls.load(data);
            Semaphore slots = new Semaphore(1);
            EmbeddedChannel server = new EmbeddedChannel(new TlsDetector(tls.getContext(), slots, true, false));
            EmbeddedChannel client = new EmbeddedChannel(ServerTls.hubClient(tls).newHandler(server.alloc(), "localhost", 7177));

            try {
                ByteBuf hello = client.readOutbound();

                Assertions.assertFalse(server.writeInbound(hello.readRetainedSlice(1)));
                server.writeInbound(hello);
                transfer(client, server);
                transfer(server, client);
                transfer(client, server);

                SslHandler handler = server.pipeline().get(SslHandler.class);

                Assertions.assertTrue(handler.handshakeFuture().isSuccess());
                Assertions.assertEquals(TlsConstants.PROTOCOL, handler.engine().getSession().getProtocol());
                Assertions.assertEquals(1, slots.availablePermits());

                client.writeOutbound(Unpooled.copyInt(42));
                transfer(client, server);

                ByteBuf frame = server.readInbound();

                Assertions.assertEquals(42, frame.readInt());
                frame.release();
            } finally {
                client.finishAndReleaseAll();
                server.finishAndReleaseAll();
            }

            Assertions.assertEquals(1, slots.availablePermits());
        }

        /** Keep the refusal inside the selected transport even for a fragmented first read. */
        @Test
        @DisplayName("An address refusal waits for TLS or a legacy prefix and flushes before close")
        void testAddressRefusal() {
            ServerTls tls = ServerTls.load(data);
            for (boolean secure : new boolean[]{false, true}) {
                Semaphore slots = new Semaphore(1);
                EmbeddedChannel server = new EmbeddedChannel(new TlsDetector(tls.getContext(), slots, true, false));
                EmbeddedChannel client = new EmbeddedChannel();
                try {
                    ServerTls.refuseWhenReady(server, () -> server.writeAndFlush(Unpooled.copyInt(0x0418))
                            .addListener(ChannelFutureListener.CLOSE));
                    Assertions.assertNull(server.readOutbound());
                    if (secure) {
                        client.pipeline().addLast(ServerTls.hubClient(tls).newHandler(client.alloc(), "localhost", 7177));
                        transfer(client, server);
                        transfer(server, client);
                        transfer(client, server);
                    } else {
                        server.writeInbound(Unpooled.wrappedBuffer(new byte[]{0}));
                        Assertions.assertNull(server.readOutbound());
                        server.writeInbound(Unpooled.wrappedBuffer(new byte[]{1}));
                    }
                    transfer(server, client);
                    ByteBuf frame = client.readInbound();
                    Assertions.assertNotNull(frame);
                    try {
                        Assertions.assertEquals(0x0418, frame.readInt());
                    } finally {
                        frame.release();
                    }
                    Assertions.assertFalse(server.isOpen());
                    Assertions.assertEquals(1, slots.availablePermits());
                } finally {
                    client.finishAndReleaseAll();
                    server.finishAndReleaseAll();
                }
            }
        }

        @Test
        @DisplayName("Player challenges use separate authenticated hub and game identities")
        void testLoginIdentities() {
            ServerTls hub = ServerTls.load(data.resolve("hub"));
            ServerTls game = ServerTls.load(data.resolve("game"));

            Assertions.assertNotEquals(hub.getIdentity().publicKey(), game.getIdentity().publicKey());
            for (ServerTls tls : new ServerTls[] { hub, game }) {
                EmbeddedChannel server = new EmbeddedChannel(tls.secure(new ChannelInboundHandlerAdapter(), false));
                EmbeddedChannel client = new EmbeddedChannel(ServerTls.hubClient(tls).newHandler(server.alloc(), "localhost", 7177));

                try {
                    ServerKey key = ServerKeys.forChannel(server);

                    Assertions.assertSame(tls.getIdentity(), key);
                    Assertions.assertEquals(0, LoginProof.feature(server, key, CapabilityConstants.CLIENT_KEYS));
                    transfer(client, server);
                    transfer(server, client);
                    transfer(client, server);
                    Assertions.assertEquals(0, LoginProof.feature(server, key, CapabilityConstants.CLIENT_SLOTS));
                    Assertions.assertEquals(CapabilityConstants.FEATURE_KEYS, LoginProof.feature(server, key, CapabilityConstants.CLIENT_KEYS));
                    Assertions.assertTrue(PlayerKeys.verify(key.publicKey(), "record", key.sign("record".getBytes(StandardCharsets.UTF_8))));
                } finally {
                    client.finishAndReleaseAll();
                    server.finishAndReleaseAll();
                }
            }
        }

        /**
         * Checks that the frame length survives detection intact.
         */

        @Test
        @DisplayName("Legacy connections keep every byte when allowed")
        void testPlainAllowed() {
            EmbeddedChannel server = new EmbeddedChannel(ServerTls.load(data).secure(new ChannelInboundHandlerAdapter(), false));

            Assertions.assertTrue(server.writeInbound(Unpooled.copyInt(42)));
            Assertions.assertEquals(0, LoginProof.feature(server, ServerKeys.forChannel(server), CapabilityConstants.CLIENT_KEYS));

            ByteBuf frame = server.readInbound();

            Assertions.assertEquals(42, frame.readInt());
            frame.release();
            server.finishAndReleaseAll();
        }

        /**
         * Checks that no legacy bytes reach the application on a strict listener.
         */

        @Test
        @DisplayName("Legacy connections receive a refusal and close")
        void testPlainRefused() {
            EmbeddedChannel server = new EmbeddedChannel(new TlsDetector(ServerTls.load(data).getContext(), new Semaphore(1), false, false));

            Assertions.assertFalse(server.writeInbound(Unpooled.copyInt(42)));

            ByteBuf refusal = server.readOutbound();

            Assertions.assertTrue(refusal.toString(StandardCharsets.US_ASCII).contains("TLS 1.3 required"));
            refusal.release();
            Assertions.assertFalse(server.isOpen());
            server.finishAndReleaseAll();
        }

        /**
         * Checks that starting TLS late cannot reset the deadline.
         */

        @Test
        @DisplayName("Half-open sockets share a cap and an absolute five-second timeout")
        void testHandshakeTimeout() {
            ServerTls tls = ServerTls.load(data);
            Semaphore slots = new Semaphore(1);
            EmbeddedChannel server = new EmbeddedChannel(new TlsDetector(tls.getContext(), slots, true, false));
            EmbeddedChannel excess = new EmbeddedChannel(new TlsDetector(tls.getContext(), slots, true, false));

            Assertions.assertFalse(excess.isOpen());
            excess.finishAndReleaseAll();

            server.advanceTimeBy(4, TimeUnit.SECONDS);
            server.runScheduledPendingTasks();
            Assertions.assertTrue(server.isOpen());
            server.writeInbound(Unpooled.wrappedBuffer(new byte[] { 0x16, 0x03 }));
            server.advanceTimeBy(1, TimeUnit.SECONDS);
            server.runScheduledPendingTasks();
            Assertions.assertFalse(server.isOpen());
            Assertions.assertEquals(1, slots.availablePermits());
            server.finishAndReleaseAll();
        }
    }

    /**
     * Checks first start and subsequent loads without writing to a real service.
     */

    @Nested
    @DisplayName("Service identity")
    class IdentityTests {
        /**
         * Checks persistence and verifies a challenge with the first public key.
         */

        @Test
        @DisplayName("Restart preserves the certificate, public key and signing ability")
        void testRestart() throws Exception {
            EmbeddedChannel first = new EmbeddedChannel(ServerTls.load(data).secure(new ChannelInboundHandlerAdapter(), false));
            Path certificate = data.resolve("public/cert.pem");
            byte[] original = Files.readAllBytes(certificate);
            EmbeddedChannel second = new EmbeddedChannel(ServerTls.load(data).secure(new ChannelInboundHandlerAdapter(), false));
            ServerIdentity key = ServerTls.getIdentity(first);
            ServerIdentity reloaded = ServerTls.getIdentity(second);
            Signature verifier = Signature.getInstance("Ed25519");

            verifier.initVerify(key.getPublicKey());
            verifier.update(original);
            Assertions.assertTrue(verifier.verify(reloaded.signChallenge(original)));
            Assertions.assertEquals(key.getFingerprint(), reloaded.getFingerprint());
            Assertions.assertArrayEquals(original, Files.readAllBytes(certificate));
            first.finishAndReleaseAll();
            second.finishAndReleaseAll();
        }
    }
}
