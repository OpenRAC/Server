package com.openrac.hub.accounts.identity;

import io.netty.channel.Channel;
import io.netty.util.AttributeKey;

import com.openrac.identity.ServerKey;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.out.HubPacket;
import com.openrac.utils.logger.Log;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A fresh signed checkpoint, with one write outstanding at a time per replica. */
public final class NameSnapshot {
    public static final int CAPABILITY = 8192;
    private static final int PART = 48 * 1024;
    private static final int MAX = 64 << 20;
    private static final AttributeKey<Boolean> sending = AttributeKey.valueOf(NameSnapshot.class, "sending");
    private static final ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().factory());
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private long index;
    private int length;

    /** Send the newest committed state without blocking a packet loop. */
    public static void send(Channel channel, Directory directory) {
        if (directory == null || channel.attr(sending).setIfAbsent(true) != null) return;
        worker.execute(() -> {
            try {
                if (!channel.isActive()) return;
                publish(channel, directory.getLog(), directory.getKey());
            } catch (RuntimeException failure) {
                channel.attr(sending).set(null);
                Log.warning("Could not send the name snapshot.");
            }
        });
    }

    static void publish(Channel channel, NameLog log, ServerKey key) {
        List<String> lines;
        long last;
        synchronized (log) {
            last = log.size();
            lines = log.snapshot(key, Instant.now().getEpochSecond());
        }
        byte[] data = String.join("\n", lines).getBytes(StandardCharsets.UTF_8);
        if (data.length > MAX) throw new IllegalArgumentException("snapshot size");
        write(channel, data, last, 0);
    }

    private static void write(Channel channel, byte[] data, long last, int offset) {
        HubPacket part = new HubPacket(Opcodes.Hub.NAME_SNAPSHOT);
        part.writeLong(last);
        part.writeInt(data.length);
        part.writeInt(offset);
        int count = Math.min(PART, data.length - offset);
        part.write(data, offset, count);
        channel.writeAndFlush(part).addListener(done -> {
            if (done.isSuccess() && offset + count < data.length)
                channel.eventLoop().execute(() -> write(channel, data, last, offset + count));
            else channel.attr(sending).set(null);
        });
    }

    /** Verify the transport index against the signed manifest before publishing any records. */
    public boolean accept(InputBuffer part, NameLog target) {
        long last = part.readLong();
        int total = part.readInt();
        int offset = part.readInt();
        if (offset != bytes.size() || last < 0 || total < 1 || total > MAX || offset >= total
                || part.size() != Math.min(PART, total - offset)) throw new IllegalArgumentException();
        if (offset == 0) {
            index = last;
            length = total;
        }
        if (last != index || total != length) throw new IllegalArgumentException();
        bytes.writeBytes(part.readRemainingBytes());
        if (bytes.size() < length) return false;

        List<String> lines = new InputBuffer(bytes.toByteArray()).readUtf8(length, MAX).lines().toList();
        if (lines.isEmpty() || !lines.getLast().startsWith("openrac-snapshot-v1:" + index + ":")) throw new IllegalArgumentException();
        target.restore(lines);
        return true;
    }
}
