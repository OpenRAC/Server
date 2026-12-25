package com.openrac.server.game.relay;

import io.netty.bootstrap.Bootstrap;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerAdapter;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.channel.local.LocalAddress;
import io.netty.channel.local.LocalChannel;
import io.netty.channel.local.LocalIoHandler;
import io.netty.channel.local.LocalServerChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.relay.RelayKind;
import com.openrac.common.utils.Clock;
import com.openrac.server.game.session.Session;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.Random;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Checks that a session's move to a new connection loses, doubles and reorders no event, while
 * other threads go on sending. The connections of these tests run on loops of their own.
 */

@DisplayName("Session Relay Tests")
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class SessionRelayTests {
    private final EventLoopGroup oldLoop = new MultiThreadIoEventLoopGroup(1, LocalIoHandler.newFactory());
    private final EventLoopGroup newLoop = new MultiThreadIoEventLoopGroup(1, LocalIoHandler.newFactory());
    private final Session sender = new Session(new EmbeddedChannel(), "Clank", true, true, true);

    /**
     * Stops the loops.
     */

    @AfterEach
    void stop() {
        for (EventLoopGroup loop : List.of(oldLoop, newLoop)) loop.shutdownGracefully(0, 1, TimeUnit.SECONDS).syncUninterruptibly();
    }

    @Test
    @DisplayName("What the client lost goes out before anything newer, and not before it hears it is back")
    void testReplayFirst() {
        EmbeddedChannel fresh = new EmbeddedChannel();
        Session session = new Session(new EmbeddedChannel(), "Ratchet", true, true, true);

        for (int i = 1; i <= 3; i++) session.getRelay().submit(create(i));

        session.rebind(fresh, 1);
        Assertions.assertNull(fresh.readOutbound());

        // An embedded channel is always on its own loop.
        session.getRelay().submit(create(4));
        fresh.runPendingTasks();

        List<Integer> tags = new ArrayList<>();
        for (OutgoingPacket packet = fresh.readOutbound(); packet != null; packet = fresh.readOutbound()) tags.add(readTag(packet));

        Assertions.assertEquals(List.of(2, 3, 4), tags);
    }

    @Test
    @DisplayName("A frame that still waited for the old connection stays ahead of newer ones")
    void testWaiting() throws Exception {
        Recorder old = connect(oldLoop);
        Recorder next = connect(newLoop);
        Session session = new Session(old.channel, "Ratchet", true, true, true);
        CountDownLatch busy = new CountDownLatch(1);

        old.channel.eventLoop().execute(() -> Assertions.assertDoesNotThrow(() -> busy.await()));
        session.getRelay().submit(create(1));
        session.rebind(next.channel, 0);
        session.getRelay().submit(create(2));
        busy.countDown();

        next.await(2);
        Assertions.assertEquals(List.of(1, 2), List.copyOf(next.tags));
        Assertions.assertTrue(old.tags.isEmpty());
    }

    @Test
    @DisplayName("Moves in the middle of the traffic lose, double and reorder nothing")
    void testMoves() throws Exception {
        int moves = 200;

        // Sent between two moves, few enough for the log to hold.
        int events = 50;
        Recorder current = connect(oldLoop);
        Session session = new Session(current.channel, "Ratchet", true, true, true);
        Semaphore budget = new Semaphore(0);
        List<Integer> received = new ArrayList<>();
        Random random = new Random(1);

        Thread other = Thread.ofPlatform().start(() -> {
            for (int i = 1; i <= moves * events; i++) {
                budget.acquireUninterruptibly();
                session.getRelay().submit(create(i));
            }
        });

        for (int i = 0; i < moves; i++) {
            Recorder next = connect(i % 2 == 0 ? newLoop : oldLoop);

            budget.release(events);
            // Some moves come early, some after everything went out.
            if (random.nextBoolean()) Thread.sleep(0, random.nextInt(500_000));
            // The server does not always notice the drop first.
            if (random.nextBoolean()) session.getPresence().leave(Clock.now());

            List<Integer> written = List.copyOf(current.tags);

            // The client read some of it, the rest was on its way.
            received.addAll(written.subList(0, written.size() - random.nextInt(Math.min(written.size(), 5) + 1)));
            session.rebind(next.channel, received.size());
            current.channel.close();
            current = next;
        }

        other.join();
        current.await(moves * events - received.size());
        received.addAll(current.tags);

        for (int i = 0; i < moves * events; i++) Assertions.assertEquals(i + 1, received.get(i));

        Assertions.assertEquals(moves * events, received.size());
    }

    @Test
    @DisplayName("The client is told of exactly the packets the old connection brought")
    void testReceived() throws Exception {
        Session session = new Session(new EmbeddedChannel(), "Ratchet", true, true, true);
        AtomicInteger relayed = new AtomicInteger();

        for (int i = 0; i < 300; i++) {
            int before = relayed.get();
            Channel old = session.getChannel();

            Thread reader = Thread.ofPlatform().start(() -> {
                while (session.getRelay().receive(old)) relayed.incrementAndGet();
            });

            while (relayed.get() < before + 10) Thread.onSpinWait();

            session.rebind(new EmbeddedChannel(), 0);
            int told = session.getRelay().getLog().getReceived();
            reader.join();

            Assertions.assertEquals(relayed.get(), told);
        }
    }

    /**
     * Builds an event that lasts.
     * @param tag A number that tells events apart.
     * @return Its frame.
     */

    private RelayFrame create(int tag) {
        return new RelayFrame(sender, ByteBuffer.allocate(5).put((byte) RelayKind.OBJECT.ordinal()).putInt(tag).array());
    }

    /**
     * @param packet A relayed event.
     * @return Its number, which follows the packet id, the sender and the kind.
     */

    private static int readTag(OutgoingPacket packet) {
        return ByteBuffer.wrap(packet.toByteArray()).getInt(6);
    }

    /**
     * Opens a connection inside this process.
     * @param loop The loop it runs on.
     * @return What notes everything written to it.
     * @throws InterruptedException If the wait for it is interrupted.
     */

    private static Recorder connect(EventLoopGroup loop) throws InterruptedException {
        Channel server = new ServerBootstrap().group(loop).channel(LocalServerChannel.class).childHandler(new Peer())
                .bind(LocalAddress.ANY).sync().channel();
        Recorder recorder = new Recorder();

        recorder.channel = new Bootstrap().group(loop).channel(LocalChannel.class).handler(recorder).connect(server.localAddress()).sync().channel();

        return recorder;
    }

    /** The other end of the connections, which hears nothing. */

    @ChannelHandler.Sharable
    private static final class Peer extends ChannelHandlerAdapter {}

    /**
     * Notes the events written to a connection instead of sending them.
     */

    private static final class Recorder extends ChannelOutboundHandlerAdapter {
        private final Queue<Integer> tags = new ConcurrentLinkedQueue<>();
        private Channel channel;

        /**
         * Notes an event.
         * @param context The handler's context.
         * @param message The packet.
         * @param promise Told at once that it went out.
         */

        @Override
        public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) {
            tags.add(readTag((OutgoingPacket) message));
            promise.setSuccess();
        }

        /**
         * Waits until events were written.
         * @param count How many.
         * @throws InterruptedException If the wait is interrupted.
         */

        private void await(int count) throws InterruptedException {
            while (tags.size() < count) Thread.sleep(1);
        }
    }
}
