package com.openrac.server.game.maps;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.server.system.constants.MapConstants;

import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.TimeUnit;

/**
 * Sends files to quick, slow and dead readers, and checks what holds them back.
 */

@DisplayName("Map Download Tests")
class MapDownloadTests {
    private static final int FAST = 1_000_000_000;

    private final CustomMap map = MapFiles.createMap(1, 41, "Docks", 1_000_000);
    private int released;

    /**
     * Holds back what is written, as a connection does whose other end stops reading.
     */

    private static final class SlowReader extends ChannelOutboundHandlerAdapter {
        private final Queue<ChannelPromise> held = new ArrayDeque<>();

        /**
         * Keeps the packet's promise open.
         * @param ctx The channel handler context.
         * @param packet The packet.
         * @param promise Completed once the reader takes it.
         */

        @Override
        public void write(ChannelHandlerContext ctx, Object packet, ChannelPromise promise) {
            held.add(promise);

            // The real buffer is full after 256 KiB.
            if (held.size() == 8) ctx.channel().unsafe().outboundBuffer().setUserDefinedWritability(1, false);
        }
    }

    /**
     * Starts a download.
     * @param channel Its connection.
     * @param throttle The shared rate.
     * @param offset The first byte.
     * @return The download.
     */

    private MapDownload start(EmbeddedChannel channel, MapThrottle throttle, int offset) {
        MapDownload download = new MapDownload(channel, map, offset, new DownloadBudget(), throttle, () -> released++);

        download.start();

        return download;
    }

    /**
     * Reads every piece sent so far and checks that they follow each other.
     * @param channel The connection.
     * @param offset Where the first one starts.
     * @return The bytes.
     */

    private static byte[] read(EmbeddedChannel channel, int offset) {
        ByteArrayOutputStream file = new ByteArrayOutputStream();

        for (OutgoingPacket packet = channel.readOutbound(); packet != null; packet = channel.readOutbound()) {
            InputBuffer payload = new InputBuffer(packet.toByteArray());

            Assertions.assertEquals(32, payload.readUnsignedByte());
            Assertions.assertEquals(5, payload.readUnsignedByte());
            Assertions.assertEquals(offset + file.size(), payload.readInt());
            Assertions.assertTrue(payload.size() >= 1 && payload.size() <= 32_768);
            file.writeBytes(payload.readRemainingBytes());
        }

        return file.toByteArray();
    }

    @Test
    @DisplayName("A quick reader gets the whole file, then the connection closes")
    void testWholeFile() {
        EmbeddedChannel channel = new EmbeddedChannel();

        start(channel, new MapThrottle(FAST, map.getSize()), 0);

        Assertions.assertArrayEquals(map.content(), read(channel, 0));
        Assertions.assertFalse(channel.isOpen());
        Assertions.assertEquals(1, released);
    }

    @Test
    @DisplayName("A download from the very end only closes")
    void testEnd() {
        EmbeddedChannel channel = new EmbeddedChannel();

        start(channel, new MapThrottle(FAST, 1), map.getSize());

        Assertions.assertNull(channel.readOutbound());
        Assertions.assertFalse(channel.isOpen());
        Assertions.assertEquals(1, released);
    }

    @Test
    @DisplayName("The shared rate holds pieces back")
    void testRate() {
        EmbeddedChannel channel = new EmbeddedChannel();

        channel.freezeTime();
        // One piece takes ten seconds here.
        start(channel, new MapThrottle(3_277, 32_768), 0);
        Assertions.assertEquals(32_768, read(channel, 0).length);

        channel.advanceTimeBy(5, TimeUnit.SECONDS);
        channel.runScheduledPendingTasks();
        Assertions.assertNull(channel.readOutbound());

        channel.advanceTimeBy(6, TimeUnit.SECONDS);
        channel.runScheduledPendingTasks();
        Assertions.assertEquals(32_768, read(channel, 32_768).length);
        Assertions.assertTrue(channel.isOpen());
        channel.finishAndReleaseAll();
        Assertions.assertEquals(1, released);
    }

    @Test
    @DisplayName("A slow reader costs one buffer of memory, and loses its place when it stops")
    void testSlowReader() {
        SlowReader reader = new SlowReader();
        EmbeddedChannel channel = new EmbeddedChannel(reader);

        channel.freezeTime();

        MapDownload download = start(channel, new MapThrottle(FAST, map.getSize()), 0);

        Assertions.assertEquals(8, reader.held.size());

        // It takes a few pieces before each second check, which is enough.
        for (int i = 0; i < 2; i++) {
            advance(channel, MapConstants.STALL_CHECK_SECONDS * 2);
            take(reader, MapConstants.STALL_PIECES);
        }

        Assertions.assertTrue(channel.isOpen());
        channel.unsafe().outboundBuffer().setUserDefinedWritability(1, true);
        download.pump();
        Assertions.assertEquals(8, reader.held.size());

        // Then it takes one piece at times to keep the place.
        advance(channel, MapConstants.STALL_CHECK_SECONDS);
        take(reader, 1);
        advance(channel, MapConstants.STALL_CHECK_SECONDS * 2);
        Assertions.assertTrue(channel.isOpen());
        take(reader, 1);
        advance(channel, MapConstants.STALL_CHECK_SECONDS * 2);
        Assertions.assertFalse(channel.isOpen());
        Assertions.assertEquals(1, released);
    }

    @Test
    @DisplayName("No download holds a place for ever")
    void testDeadline() {
        SlowReader reader = new SlowReader();
        EmbeddedChannel channel = new EmbeddedChannel(reader);

        channel.freezeTime();
        start(channel, new MapThrottle(FAST, map.getSize()), 0);


        for (int i = 0; i < MapConstants.MAX_DOWNLOAD_SECONDS && channel.isOpen(); i += MapConstants.STALL_CHECK_SECONDS) {
            take(reader, Math.min(MapConstants.STALL_PIECES, reader.held.size()));
            channel.unsafe().outboundBuffer().setUserDefinedWritability(1, true);
            advance(channel, MapConstants.STALL_CHECK_SECONDS);
        }

        Assertions.assertFalse(channel.isOpen());
        Assertions.assertEquals(1, released);
    }

    /**
     * Has the reader take the oldest pieces.
     * @param reader The reader.
     * @param pieces How many.
     */

    private static void take(SlowReader reader, int pieces) {
        for (int i = 0; i < pieces; i++) reader.held.remove().setSuccess();
    }

    @Test
    @DisplayName("Asking over and over does not fill the line for the others")
    void testAbandoned() {
        EmbeddedChannel channel = new EmbeddedChannel();

        channel.freezeTime();
        // One piece takes ten seconds here, so the second one waits.
        MapThrottle throttle = new MapThrottle(3_277, 32_768);

        start(channel, throttle, 0).stop();
        Assertions.assertFalse(channel.isOpen());
        Assertions.assertEquals(1, released);

        // The next one waits as if the last was never there.
        Assertions.assertTrue(throttle.reserve(32_768, System.nanoTime()) <= TimeUnit.SECONDS.toNanos(10));
    }

    /**
     * Lets time pass, one second at a time, as timers follow each other.
     * @param channel The connection.
     * @param seconds How long.
     */

    private static void advance(EmbeddedChannel channel, int seconds) {
        for (int i = 0; i < seconds; i++) {
            channel.advanceTimeBy(1, TimeUnit.SECONDS);
            channel.runScheduledPendingTasks();
        }
    }

    @Test
    @DisplayName("Downloads take turns, and a quiet line saves up no more than one burst")
    void testThrottle() {
        MapThrottle throttle = new MapThrottle(1_000, 500);
        long second = TimeUnit.SECONDS.toNanos(1);

        Assertions.assertEquals(0, throttle.reserve(500, 0));
        Assertions.assertEquals(second / 2, throttle.reserve(500, 0));
        Assertions.assertEquals(second, throttle.reserve(500, 0));
        // An hour later there is one burst, not an hour's worth.
        Assertions.assertEquals(0, throttle.reserve(500, 3_600 * second));
        Assertions.assertEquals(second / 2, throttle.reserve(500, 3_600 * second));
        // The clock may start below zero.
        Assertions.assertEquals(0, new MapThrottle(1_000, 500).reserve(500, -5 * second));
    }

    @Test
    @DisplayName("Slots are limited in all and per address")
    void testSlots() throws Exception {
        DownloadSlots slots = new DownloadSlots(3, 2);
        InetAddress first = InetAddress.getByAddress(new byte[] {10, 0, 0, 1});
        InetAddress second = InetAddress.getByAddress(new byte[] {10, 0, 0, 2});

        Assertions.assertTrue(slots.open(first));
        Assertions.assertTrue(slots.open(first));
        Assertions.assertFalse(slots.open(first));
        Assertions.assertTrue(slots.open(second));
        Assertions.assertFalse(slots.open(second));
        slots.close(first);
        Assertions.assertTrue(slots.open(second));

        // One IPv6 household has more addresses than anybody can count.
        DownloadSlots single = new DownloadSlots(3, 1);

        Assertions.assertTrue(single.open(InetAddress.getByName("2001:db8::1")));
        Assertions.assertFalse(single.open(InetAddress.getByName("2001:db8::2")));
        Assertions.assertTrue(single.open(InetAddress.getByName("2001:db8:0:1::1")));
    }

    @Test
    @DisplayName("A player may take three of the largest files at once")
    void testBudget() {
        DownloadBudget budget = new DownloadBudget();

        for (int i = 0; i < MapConstants.BUDGET_FILES; i++) {
            Assertions.assertTrue(budget.covers(MapConstants.MAP_MAX_BYTES));
            Assertions.assertTrue(budget.take(MapConstants.MAP_MAX_BYTES));
        }

        Assertions.assertFalse(budget.covers(MapConstants.MAP_MAX_BYTES));
        Assertions.assertFalse(budget.take(MapConstants.MAP_MAX_BYTES));
    }
}
