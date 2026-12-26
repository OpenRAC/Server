package com.openrac.server.net.datagrams;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.server.SecureTestCase;

import java.net.InetSocketAddress;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Checks a secure connection shared by two datagram loops.
 */

@DisplayName("Secure link loop tests")
class SecureLinkLoopTests extends SecureTestCase {
    /**
     * Binds can reach the loops in either order.
     */

    @Nested
    @DisplayName("Concurrent binds")
    class BindTests {
        @Test
        @DisplayName("A delayed bind cannot undo the newer endpoint or its listen flag")
        void testDelayedBind() throws Exception {
            SecurePeer peer = new SecurePeer();
            SecureLink link = peer.session.getDatagrams().getSecure();
            InetSocketAddress previous = peer.address;
            ByteBuf wire = Unpooled.wrappedBuffer(peer.seal(0, 1, new byte[]{0}));
            ByteBuf body = Unpooled.buffer(1);

            try {
                // The first loop pauses after accepting the old bind.
                SecureHeader header = SecureHeader.read(wire);
                Assertions.assertTrue(link.open(header, wire, body));
                peer.address = new InetSocketAddress("127.0.0.1", 6000);
                peer.bind(2);

                // Turning voice off normally bypasses the spacing between binds.
                link.bind(udp, previous, header.sequence(), body.getByte(0), now);
                Assertions.assertTrue(link.isBoundTo(peer.address, now));
                Assertions.assertTrue(link.isListening(now));
                Assertions.assertNull(udp.readOutbound());
            } finally {
                body.release();
                wire.release();
            }
        }

        @Test
        @DisplayName("Of two copies that reach two loops at once only one counts")
        void testLoops() throws Exception {
            SecurePeer peer = new SecurePeer();
            SecureLink link = peer.session.getDatagrams().getSecure();

            try (ExecutorService loops = Executors.newFixedThreadPool(2)) {
                for (int i = 1; i <= 500; i++) {
                    byte[] wire = peer.seal(0, i, new byte[]{1});
                    CyclicBarrier together = new CyclicBarrier(2);
                    Callable<Boolean> receive = () -> {
                        ByteBuf datagram = Unpooled.wrappedBuffer(wire);
                        ByteBuf body = Unpooled.buffer(1);

                        try {
                            SecureHeader header = SecureHeader.read(datagram);

                            together.await();
                            return link.open(header, datagram, body);
                        } finally {
                            body.release();
                            datagram.release();
                        }
                    };

                    Future<Boolean> first = loops.submit(receive);
                    Future<Boolean> second = loops.submit(receive);

                    Assertions.assertNotEquals(first.get(), second.get());
                }
            }
        }
    }
}
