package com.openrac.server.game.session;

import io.netty.channel.Channel;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.net.packets.out.HubPacket;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.logger.Log;
import com.openrac.hub.controllers.DirectoryController;
import com.openrac.hub.directory.NameLog;
import com.openrac.hub.directory.SnapshotAssembly;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.system.constants.NameConstants;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Keeps the {@link NameReplica} level with the hub's name log, over the registered hub link. One
 * worker verifies every page in order, off the packet loop, and alone touches this class's fields.
 */

public final class NameFeed {
    private static final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().factory());

    private static Channel source; // The registered link pages come from, or null.
    private static Channel pending; // The link a page or snapshot was asked of, or null.
    private static long requestedAt; // System.nanoTime() of that request.
    private static boolean snapshots; // Whether an empty replica starts from the hub's snapshot.
    private static SnapshotAssembly download; // The snapshot being received, or null.

    /**
     * Starts asking the hub for name log pages, when this server follows a directory.
     * @param channel The newly registered hub link.
     * @param sendsSnapshots Whether the hub can send its whole log as one snapshot.
     */

    public static void subscribe(Channel channel, boolean sendsSnapshots) {
        // Private servers do not follow a directory without an explicit pin.
        if (!isFollowing()) return;

        worker.execute(() -> {
            source = channel;
            snapshots = sendsSnapshots;
            forget();
        });

        ScheduledFuture<?> poll = worker.scheduleWithFixedDelay(() -> request(channel), 0, NameConstants.POLL_MINUTES, TimeUnit.MINUTES);

        channel.closeFuture().addListener(ignored -> {
            poll.cancel(false);
            worker.execute(() -> unsubscribe(channel));
        });
    }

    /**
     * Drops a closed link, unless a newer one took its place.
     * @param channel The link that closed.
     */

    private static void unsubscribe(Channel channel) {
        // The hub may have been reached again before the old link closed.
        if (source != channel) return;

        source = null;
        forget();
    }

    /**
     * Shows new names to connected players when the hub in this process changes its log.
     */

    public static void announce() {
        worker.execute(SessionController::refreshNames);
    }

    /**
     * Requests a page after the hub reports new entries.
     * @param channel The link reporting new entries.
     */

    public static void refresh(Channel channel) {
        worker.execute(() -> request(channel));
    }

    /**
     * Takes one part of the snapshot this server asked for.
     * @param channel The registered hub link.
     * @param payload The part, already detached from Netty's buffer.
     */

    public static void receiveSnapshot(Channel channel, InputBuffer payload) {
        worker.execute(() -> {
            // Ignore a snapshot nobody asked this link for.
            if (pending != channel || download == null || !channel.isActive()) return;

            try {
                requestedAt = System.nanoTime();

                // More parts are on their way.
                if (!download.accept(payload, NameReplica.getLog())) return;

                snapshots = false;
                forget();
                SessionController.refreshNames();
                request(channel);
            } catch (RuntimeException invalid) {
                forget();
                Log.warning("Rejected the name snapshot. Check NAMES_HUB_KEY. Will retry.");
            }
        });
    }

    /**
     * Verifies and appends one page of the hub's name log.
     * @param channel The registered hub link.
     * @param payload Ordered page, already detached from Netty's buffer.
     */

    public static void receivePage(Channel channel, InputBuffer payload) {
        worker.execute(() -> {
            // Ignore unsolicited pages and replies from a replaced connection.
            if (pending != channel || download != null || !channel.isActive()) return;

            pending = null;

            try {
                NameLog log = NameReplica.getLog();
                long last = append(log, payload);

                // Ask for another page only after verifying this one.
                if (log.getSize() < last) request(channel);
                // The last page completes the names.
                else SessionController.refreshNames();
            } catch (RuntimeException invalid) {
                Log.warning("Rejected an invalid name log page from the hub.");
            }
        });
    }

    /**
     * Appends a page's entries, each of which the log checks.
     * @param log The replica.
     * @param payload The hub's last entry number, then the entries that follow the replica's.
     * @return The hub's last entry number.
     */

    private static long append(NameLog log, InputBuffer payload) {
        long last = payload.readLong();

        // A short or empty page must never trigger a request loop.
        if (last < log.getSize() || last > log.getSize() && payload.size() == 0) throw new IllegalArgumentException();

        // The rest of the page is one entry after another.
        while (payload.size() > 0) {
            // A page must not carry entries beyond its stated size.
            if (log.getSize() >= last) throw new IllegalArgumentException();

            log.accept(payload.readString());
        }

        return last;
    }

    /**
     * Asks the hub for the next name log page, unless one is already on its way.
     * @param channel The server's registered link.
     */

    private static void request(Channel channel) {
        // Combine notifications while a page is already on its way.
        if (source != channel || !channel.isActive() || !isFollowing() || isWaiting(channel)) return;

        pending = channel;
        requestedAt = System.nanoTime();

        // An empty replica takes everything at once when the hub offers it.
        if (snapshots && NameReplica.getLog().getSize() == 0) {
            download = new SnapshotAssembly();
            channel.writeAndFlush(new HubPacket(Opcodes.Hub.NAME_SNAPSHOT));
            return;
        }

        OutputBuffer payload = new OutputBuffer();
        payload.writeLong(NameReplica.getLog().getSize());

        channel.writeAndFlush(new HubPacket(Opcodes.Hub.NAMES, payload));
    }

    /**
     * Forgets the request in flight and what it brought so far.
     */

    private static void forget() {
        pending = null;
        download = null;
    }

    /**
     * @return Whether this server trusts a hub elsewhere for its names.
     */

    private static boolean isFollowing() {
        return DirectoryController.getDirectory() == null && PlayerKeys.isValid(NameConstants.NAMES_HUB_KEY);
    }

    /**
     * @param channel The registered hub link.
     * @return Whether a request on that link may still be answered.
     */

    private static boolean isWaiting(Channel channel) {
        return pending == channel && System.nanoTime() - requestedAt < TimeUnit.SECONDS.toNanos(NameConstants.REQUEST_TIMEOUT_SECONDS);
    }
}
