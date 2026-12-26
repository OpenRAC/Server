package com.openrac.server.game.relay;

import io.netty.channel.Channel;

import com.openrac.common.net.packets.model.relay.RoomChannel;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.RelayConstants;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * What a receiver's connection gets of the relay when it stops reading (a map load, a hitch): its
 * outbound buffer past the high water mark makes it unwritable, and from then on replaceable state
 * is held here, a few samples per sender, channel and player, instead of queueing every stale frame.
 * Events still go out, after the held state of their own sender, so no sender's frames are
 * reordered. Once writable again, the held state follows in the order it came. A
 * receiver whose backlog keeps growing is closed. Frames are handed in from any thread and only
 * written on the connection's loop. The replay log's lock guards both queues, since a resume takes
 * over what nobody wrote yet.
 */

public class Outbox {
    private final Channel channel;
    private final Session receiver;
    private final ReplayLog log;

    private final Deque<RelayFrame> waiting = new ArrayDeque<>(); // Handed in, oldest first.
    private final LinkedHashSet<RelayFrame> held = new LinkedHashSet<>(); // Replaceable frames, oldest first.
    private final Map<Long, Deque<RelayFrame>> heldByKey = new HashMap<>(); // The same by sender, channel and player.
    private long heldBytes;

    // Only used on the loop.
    private final List<RelayFrame> ready = new ArrayList<>(); // Counted as sent, to be written now.
    private final Map<RelayFrame, DropReason> dropped = new HashMap<>();
    private long backlog; // Bytes written since the connection stopped being writable.
    private boolean delivering;

    /**
     * Creates the outbox of one connection.
     * @param channel The connection.
     * @param receiver The session on it.
     * @param log The session's log of what the connection may lose.
     */

    Outbox(Channel channel, Session receiver, ReplayLog log) {
        this.channel = channel;
        this.receiver = receiver;
        this.log = log;
    }

    /**
     * Takes a frame in behind the others. Called with the log's lock.
     * @param frame The frame.
     */

    void add(RelayFrame frame) {
        waiting.add(frame);
    }

    /**
     * Leaves what waits to the outbox of the next connection. Called with the log's lock, and
     * nothing comes in afterwards. The movement held is too old by now.
     * @param next That outbox.
     */

    void retire(Outbox next) {
        next.waiting.addAll(waiting);
        waiting.clear();
        held.clear();
        heldByKey.clear();
        heldBytes = 0;
    }

    /**
     * Sends what waits, in the order it was handed in.
     */

    void flush() {
        // From the connection's own loop a frame goes at once.
        if (channel.eventLoop().inEventLoop()) deliver();
        else flushLater();
    }

    /**
     * Sends what waits once the loop is done with its current work.
     */

    void flushLater() {
        channel.eventLoop().execute(this::deliver);
    }

    /**
     * Sends everything held, once the connection reads again.
     */

    void drain() {
        // After a resume the old connection's loop can still ask.
        channel.eventLoop().execute(() -> {
            backlog = 0;
            deliver();
        });
    }

    /**
     * Writes what waits, frame by frame.
     */

    private void deliver() {
        // A write can lead back here. The outer call sends the rest.
        if (delivering) return;

        delivering = true;

        try {
            while (pick()) {
                // Both may take other locks, so the log's is free again.
                dropped.forEach((frame, reason) -> receiver.getRelay().getStats().drop(reason, frame, receiver));
                ready.forEach(this::write);

                // Only a connection that does not read has a queue.
                if (!channel.isWritable()) note();
            }
        } finally {
            delivering = false;
        }
    }

    /**
     * Picks what to write next. It is counted in the same step, so a resume finds each frame either
     * waiting or in the log.
     * @return Whether there was anything to do.
     */

    private boolean pick() {
        ready.clear();
        dropped.clear();

        synchronized (log) {
            // Writes from other threads can change it at any time.
            boolean writable = channel.isWritable();

            // A writable channel first flushes what an earlier stall held.
            if (writable) release(null);

            RelayFrame next = waiting.poll();

            // An earlier task sent it, or a resume took it along.
            if (next != null) sort(next, writable);

            ready.forEach(log::addSent);

            return next != null || !ready.isEmpty();
        }
    }

    /**
     * Decides whether a frame is ready, held or dropped. Called with the log's lock.
     * @param frame The frame.
     * @param writable Whether the connection takes writes.
     */

    private void sort(RelayFrame frame, boolean writable) {
        // The connection closed, which the session may not know yet.
        if (receiver.isAway() || !channel.isActive()) {
            dropped.put(frame, receiver.isAway() ? DropReason.AWAY : DropReason.CLOSED);
            log.addMissed(frame);
            return;
        }

        // A stalled connection queues frames instead of writing.
        if (!writable) {
            // Stale movement is replaced, not queued.
            if (frame.isReplaceable()) {
                hold(frame);
                return;
            }

            // An event follows its own sender's held state, never overtakes it.
            release(frame.getSender());
        }

        ready.add(frame);
    }

    /**
     * Holds a replaceable frame, dropping the oldest of its key past the limit.
     * @param frame The frame.
     */

    private void hold(RelayFrame frame) {
        Deque<RelayFrame> same = heldByKey.computeIfAbsent(frame.getKey(), key -> new ArrayDeque<>());

        held.add(frame);
        same.add(frame);
        heldBytes += frame.getLength();

        // The oldest is the one the game misses least.
        while (same.size() > getLimit(frame)) discard(same);

        // Quiet players can still hold their earlier, larger shares.
        while (held.size() > RelayConstants.HELD_SAMPLES) discard(heldByKey.get(held.getFirst().getKey()));
    }

    /**
     * Drops the oldest sample of one player from both queues.
     * @param samples That player's held samples.
     */

    private void discard(Deque<RelayFrame> samples) {
        RelayFrame stale = samples.removeFirst();

        // A departed player may never send again.
        if (samples.isEmpty()) heldByKey.remove(stale.getKey());

        held.remove(stale);
        heldBytes -= stale.getLength();
        dropped.put(stale, DropReason.REPLACED);
    }

    /**
     * @param frame A replaceable frame.
     * @return How many of its key are worth holding.
     */

    private int getLimit(RelayFrame frame) {
        // Each command replaces the last.
        if (frame.getChannel() != RoomChannel.PLAYER_STATE_STREAM) return 1;

        // Each sample has input of its own, but many are old news.
        return Math.clamp(RelayConstants.HELD_SAMPLES / heldByKey.size(), RelayConstants.LEAST_HELD_SAMPLES, RelayConstants.MAX_HELD_SAMPLES);
    }

    /**
     * Readies the held frames of one sender, or of all, in the order they were held.
     * @param sender The sender whose frames go, or null for every sender.
     */

    private void release(Session sender) {
        Iterator<RelayFrame> frames = held.iterator();

        // Released frames leave the queue while it is walked.
        while (frames.hasNext()) {
            RelayFrame frame = frames.next();

            // Another sender's state may wait for the connection to read again.
            if (sender != null && frame.getSender() != sender) continue;

            frames.remove();
            heldByKey.remove(frame.getKey());
            heldBytes -= frame.getLength();
            ready.add(frame);
        }
    }

    /**
     * Writes one frame and counts it.
     * @param frame The frame.
     */

    private void write(RelayFrame frame) {
        channel.writeAndFlush(frame.getPacket());
        receiver.getRelay().getStats().sent(frame);

        // Only bytes past the high water mark count as a backlog.
        if (!channel.isWritable()) backlog += frame.getLength();
    }

    /**
     * Records the queue's depth and closes a receiver that has stopped reading for good.
     */

    private void note() {
        long queued;

        synchronized (log) {
            queued = backlog + heldBytes;
            receiver.getRelay().getStats().queued(held.size(), queued);
        }

        // Past the cap the receiver is not coming back.
        if (queued <= RelayConstants.RELAY_BACKLOG_BYTES || !channel.isActive()) return;

        Log.warning(SessionController.describe(receiver) + " stopped reading with " + queued + " relay bytes waiting, closing.");
        channel.close();
    }
}
