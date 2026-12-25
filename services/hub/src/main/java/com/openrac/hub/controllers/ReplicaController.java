package com.openrac.hub.controllers;

import io.netty.channel.Channel;
import io.netty.channel.group.ChannelGroup;
import io.netty.channel.group.DefaultChannelGroup;
import io.netty.util.concurrent.GlobalEventExecutor;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.net.packets.out.HubPacket;
import com.openrac.hub.directory.Directory;
import com.openrac.hub.directory.NameLog;
import com.openrac.hub.system.constants.DirectoryConstants;
import com.openrac.hub.worker.SnapshotWorker;

/**
 * Keeps the game servers' copies of the name directory up to date over their registered links.
 */

public final class ReplicaController {
    // Closed channels leave the group on their own.
    private static final ChannelGroup subscribers = new DefaultChannelGroup(GlobalEventExecutor.INSTANCE);

    private static volatile Runnable listener = () -> {}; // A game server in this process, which shares the log.

    /**
     * @param listener Runs after each change of the log.
     */

    public static void setListener(Runnable listener) {
        ReplicaController.listener = listener;
    }

    /**
     * Sends the entries after a server's last one, and tells it about later ones.
     * @param channel Registered game server.
     * @param cursor Last verified sequence on that server.
     */

    public static void sendEntries(Channel channel, long cursor) {
        Directory directory = DirectoryController.getDirectory();

        // A legacy hub has no verified entries to offer.
        if (directory == null || cursor < 0) return;

        subscribers.add(channel);
        channel.writeAndFlush(new HubPacket(Opcodes.Hub.NAMES, createPage(directory.getLog(), cursor)));
    }

    /**
     * @param log The log.
     * @param cursor The last entry the reader has.
     * @return The log's size, then the next entries.
     */

    private static OutputBuffer createPage(NameLog log, long cursor) {
        OutputBuffer page = new OutputBuffer();

        synchronized (log) {
            long last = log.getSize();
            long end = Math.min(last, cursor + DirectoryConstants.ENTRIES_PER_PACKET);

            page.writeLong(last);

            for (long number = cursor + 1; number <= end; number++) page.writeString(log.getEntry(number));
        }

        return page;
    }

    /**
     * Sends a whole signed copy, for a server too far behind for single entries.
     * @param channel Registered game server.
     */

    public static void sendSnapshot(Channel channel) {
        SnapshotWorker.send(channel, DirectoryController.getDirectory());
    }

    /**
     * Wakes subscribed servers immediately on a revocation or a new claim.
     */

    public static void announceChange() {
        subscribers.writeAndFlush(new HubPacket(Opcodes.Hub.NAMES_CHANGED));
        listener.run();
    }
}
