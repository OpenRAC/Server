package com.openrac.hub.worker;

import io.netty.channel.Channel;
import io.netty.util.AttributeKey;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.out.HubPacket;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.logger.Log;
import com.openrac.hub.directory.Directory;
import com.openrac.hub.directory.NameLog;
import com.openrac.hub.system.constants.DirectoryConstants;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Sends game servers a fresh signed copy of the name directory, one write outstanding at a time.
 */

public final class SnapshotWorker {
    private static final AttributeKey<Boolean> sending = AttributeKey.valueOf(SnapshotWorker.class, "sending");
    private static final ExecutorService executor = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().factory());

    /**
     * Sends the newest committed state without blocking a packet loop.
     * @param channel The game server's connection.
     * @param directory The directory, or null on a hub without one.
     */

    public static void send(Channel channel, Directory directory) {
        // One copy at a time is plenty for a replica.
        if (directory == null || channel.attr(sending).setIfAbsent(true) != null) return;

        executor.execute(() -> {
            try {
                // The server may have left while this waited.
                if (channel.isActive()) publish(channel, directory.getLog(), directory.getKey());
            } catch (RuntimeException exception) {
                channel.attr(sending).set(null);
                Log.warning("Could not send the name snapshot.");
            }
        });
    }

    /**
     * Creates a snapshot and starts sending it.
     * @param channel The game server's connection.
     * @param log The log to copy.
     * @param key The key that signs the copy.
     */

    static void publish(Channel channel, NameLog log, ServerKey key) {
        List<String> lines;
        long last;

        synchronized (log) {
            last = log.getSize();
            lines = log.createSnapshot(key, Instant.now().getEpochSecond());
        }

        byte[] data = String.join("\n", lines).getBytes(StandardCharsets.UTF_8);

        // No replica would take more.
        if (data.length > DirectoryConstants.MAX_SNAPSHOT_BYTES) throw new IllegalArgumentException("snapshot size");

        write(channel, data, last, 0);
    }

    /**
     * Writes one part, and the next once it is out.
     * @param channel The game server's connection.
     * @param data The whole snapshot.
     * @param last The last entry it includes.
     * @param offset Where this part starts.
     */

    private static void write(Channel channel, byte[] data, long last, int offset) {
        int count = Math.min(DirectoryConstants.SNAPSHOT_PART_BYTES, data.length - offset);
        HubPacket part = new HubPacket(Opcodes.Hub.NAME_SNAPSHOT);

        part.writeLong(last);
        part.writeInt(data.length);
        part.writeInt(offset);
        part.write(data, offset, count);

        channel.writeAndFlush(part).addListener(done -> {
            // A lost connection ends the copy like its last part does.
            if (done.isSuccess() && offset + count < data.length)
                channel.eventLoop().execute(() -> write(channel, data, last, offset + count));
            else channel.attr(sending).set(null);
        });
    }
}
