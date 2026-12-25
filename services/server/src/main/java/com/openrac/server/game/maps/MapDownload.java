package com.openrac.server.game.maps;

import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;

import com.openrac.common.net.packets.out.MapsPacket;
import com.openrac.common.system.constants.CustomMapConstants;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.system.constants.MapConstants;

import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Sends one map file down a connection of its own. The next piece only goes out when the player
 * has taken the last ones and the shared rate allows it, so a slow player costs little memory.
 * Everything runs on the connection's event loop, but {@link #stop()}, which any thread may call.
 */

public final class MapDownload {
    private final Channel channel;
    private final CustomMap map;
    private final DownloadBudget budget;
    private final MapThrottle throttle;

    private final Runnable release; // Gives the slot back.
    private final AtomicBoolean released = new AtomicBoolean();

    private int offset;
    private int held; // The next piece's length while the rate holds it back.

    private int pending; // Pieces written that the player has not taken yet.
    private long progress; // Pieces it took.
    private long lastProgress;
    private int stalls; // Checks in a row without progress.

    /**
     * @param channel The download's own connection.
     * @param map The map.
     * @param offset The first byte to send.
     * @param budget What the player may still download.
     * @param throttle The rate all downloads share.
     * @param release Gives the download's slot back.
     */

    public MapDownload(Channel channel, CustomMap map, int offset, DownloadBudget budget, MapThrottle throttle, Runnable release) {
        this.channel = channel;
        this.map = map;
        this.offset = offset;
        this.budget = budget;
        this.throttle = throttle;
        this.release = release;
    }

    /**
     * Starts sending.
     */

    public void start() {
        Future<?> watch = channel.eventLoop().scheduleWithFixedDelay(this::checkProgress, MapConstants.STALL_CHECK_SECONDS, MapConstants.STALL_CHECK_SECONDS,
                TimeUnit.SECONDS);
        Future<?> deadline = channel.eventLoop().schedule(() -> abort("took too long"), MapConstants.MAX_DOWNLOAD_SECONDS, TimeUnit.SECONDS);

        channel.closeFuture().addListener(closed -> {
            watch.cancel(false);
            deadline.cancel(false);
            free();

            // Else asking over and over would use up the rate.
            if (held > 0) throttle.giveBack(held);
        });

        pump();
    }

    /**
     * Sends as much as the player and the shared rate take now.
     */

    public void pump() {
        while (held == 0 && channel.isActive() && channel.isWritable()) {
            int length = Math.min(CustomMapConstants.CHUNK_BYTES, map.getSize() - offset);

            // The player asked from the very end, or has it all.
            if (length == 0) {
                // Closing waits for the last pieces.
                if (pending == 0) channel.close();
                return;
            }

            // The start checked this, so only a race gets here.
            if (!budget.take(length)) {
                abort("used up what it may download");
                return;
            }

            long delay = throttle.reserve(length, System.nanoTime());

            // The line is free.
            if (delay == 0) {
                send(length);
                continue;
            }

            held = length;
            channel.eventLoop().schedule(() -> {
                held = 0;
                send(length);
                pump();
            }, delay, TimeUnit.NANOSECONDS);
        }
    }

    /**
     * Writes one piece, whose turn it is.
     * @param length Its length.
     */

    private void send(int length) {
        // The player may have gone while the piece waited.
        if (!channel.isActive()) return;

        int start = offset;

        // Writing can call pump() again, which goes on from here.
        offset += length;
        pending++;

        ChannelFuture written = channel.writeAndFlush(MapsPacket.createData(map.content(), start, length));

        written.addListener((ChannelFutureListener) done -> {
            pending--;
            progress++;
        });

        // The end of the file is the end of the connection.
        if (start + length == map.getSize()) written.addListener(ChannelFutureListener.CLOSE);
    }

    /**
     * Gives up on a player that takes next to nothing. Waiting for the shared rate is not its fault.
     */

    private void checkProgress() {
        boolean stalled = pending > 0 && held == 0 && progress - lastProgress < MapConstants.STALL_PIECES;

        stalls = stalled ? stalls + 1 : 0;
        lastProgress = progress;

        // Its slot is for somebody who reads.
        if (stalls == MapConstants.STALL_CHECKS) abort("was too slow");
    }

    /**
     * Ends the download early. The player can ask again from where it got to.
     * @param reason Why.
     */

    private void abort(String reason) {
        Log.info("Download " + channel.id().asShortText() + " of map " + map.number() + " " + reason + " at " + offset + " of " + map.getSize() + " bytes, closing.");
        stop();
    }

    /**
     * Ends the download, freeing its slot at once.
     */

    public void stop() {
        free();
        channel.close();
    }

    /**
     * Gives the slot back, once.
     */

    private void free() {
        // Stopping also closes the connection, which frees it too.
        if (released.compareAndSet(false, true)) release.run();
    }
}
