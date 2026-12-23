package com.openrac.server.game.relay;

import io.netty.channel.Channel;

import com.openrac.common.utils.logger.Log;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.RelayConstants;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What a receiver's connection gets of the relay when it stops reading (a map load, a hitch): its
 * outbound buffer past the high water mark makes it unwritable, and from then on replaceable state
 * is held here, the newest per sender, channel and player, instead of queueing every stale frame.
 * Events still go out, after the held state of their own sender, so no sender's frames are
 * reordered. Once writable again, the held state follows in the order it was last replaced. A
 * receiver whose backlog keeps growing is closed. Everything here runs on the connection's loop.
 */

public class Outbox {
    private final Channel channel;
    private final Session receiver;

    private final Map<Long, RelayFrame> held = new LinkedHashMap<>(); // Newest replaceable frame by key.
    private long heldBytes;
    private long backlog; // Bytes written since the connection stopped being writable.

    /**
     * Creates the outbox of one connection.
     * @param channel The connection.
     * @param receiver The session on it.
     */

    public Outbox(Channel channel, Session receiver) {
        this.channel = channel;
        this.receiver = receiver;
    }

    /**
     * Hands a frame to the connection's loop, which keeps the order frames were handed in.
     * @param frame The frame.
     */

    public void submit(RelayFrame frame) {
        // From the connection's own loop a frame goes at once.
        if (channel.eventLoop().inEventLoop()) deliver(frame);
        else channel.eventLoop().execute(() -> deliver(frame));
    }

    /**
     * Writes a frame, or holds it while the connection does not read.
     * @param frame The frame.
     */

    void deliver(RelayFrame frame) {
        // The connection closed, or the session moved to a new one.
        if (!channel.isActive() || !receiver.isOn(channel)) {
            receiver.getRelay().getStats().drop(DropReason.CLOSED, frame, receiver);
            return;
        }

        // A stalled connection queues frames instead of writing.
        if (!channel.isWritable()) {
            // Stale movement is replaced, not queued.
            if (frame.isReplaceable()) {
                hold(frame);
                return;
            }

            // An event follows its own sender's held state, never overtakes it.
            release(frame.getSender());
        }
        // A writable channel first flushes what an earlier stall held.
        else if (!held.isEmpty()) release(null);

        write(frame);
    }

    /**
     * Sends everything held, once the connection reads again.
     */

    public void drain() {
        release(null);
        backlog = 0;
    }

    /**
     * Holds a replaceable frame, dropping the one it replaces.
     * @param frame The frame.
     */

    private void hold(RelayFrame frame) {
        RelayFrame stale = held.remove(frame.getKey());

        // The frame it replaces never goes out.
        if (stale != null) {
            heldBytes -= stale.getLength();
            receiver.getRelay().getStats().drop(DropReason.REPLACED, stale, receiver);
        }

        // Re-inserted, so the held frames keep the order of their newest version.
        held.put(frame.getKey(), frame);
        heldBytes += frame.getLength();

        note();
    }

    /**
     * Writes the held frames of one sender, or of all, in the order they were held.
     * @param sender The sender whose frames go, or null for every sender.
     */

    private void release(Session sender) {
        Iterator<RelayFrame> frames = held.values().iterator();

        // Written frames leave the map while it is walked.
        while (frames.hasNext()) {
            RelayFrame frame = frames.next();

            // Another sender's state may wait for the connection to read again.
            if (sender != null && frame.getSender() != sender) continue;

            frames.remove();
            heldBytes -= frame.getLength();
            write(frame);
        }
    }

    /**
     * Writes one frame and counts it, closing a connection whose backlog will not clear.
     * @param frame The frame.
     */

    private void write(RelayFrame frame) {
        channel.writeAndFlush(frame.getPacket());
        receiver.getRelay().getStats().sent(frame);

        // Only bytes past the high water mark count as a backlog.
        if (channel.isWritable()) return;

        backlog += frame.getLength();
        note();
    }

    /**
     * Records the queue's depth and closes a receiver that has stopped reading for good.
     */

    private void note() {
        receiver.getRelay().getStats().queued(held.size(), backlog + heldBytes);

        // Past the cap the receiver is not coming back.
        if (backlog + heldBytes <= RelayConstants.RELAY_BACKLOG_BYTES || !channel.isActive()) return;

        Log.warning(SessionController.describe(receiver) + " stopped reading with " + (backlog + heldBytes)
                + " relay bytes waiting, closing.");
        channel.close();
    }
}
