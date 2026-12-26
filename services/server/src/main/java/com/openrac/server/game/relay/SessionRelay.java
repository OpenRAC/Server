package com.openrac.server.game.relay;

import io.netty.channel.Channel;

import com.openrac.common.utils.Clock;
import com.openrac.server.game.session.Session;

import java.util.List;

/**
 * One session's end of the relay: what it may still send, what waits for it while its connection
 * does not read, and the counters of both. A resume replaces the outbox with the connection, so
 * that is volatile; the budget has a lock of its own and the counters are atomic.
 */

public final class SessionRelay {
    private final Session session;
    private final RelayBudget budget = new RelayBudget();
    private final RelayStats stats = new RelayStats();

    private final ReplayLog log;

    private volatile Outbox outbox; // Replaced with the channel, under the log's lock.

    /**
     * Starts on the session's first connection.
     * @param session The session.
     * @param channel The connection it is on.
     */

    public SessionRelay(Session session, Channel channel) {
        this.session = session;
        this.log = new ReplayLog(session);
        this.outbox = new Outbox(channel, session, log);
    }

    /**
     * Follows the session to a new connection, which goes on where the old one stopped. The session
     * is on it by now and no longer away.
     * @param channel The new connection.
     * @param received How many RELAY packets the client got, or -1 for one that does not count.
     */

    public void rebind(Channel channel, int received) {
        Outbox next = new Outbox(channel, session, log);

        // Every frame counts for the old connection or for this one.
        synchronized (log) {
            List<RelayFrame> lost = log.take(received, Clock.now());

            // Older games go on without what the old connection lost.
            if (received >= 0) lost.forEach(next::add);

            outbox.retire(next);
            outbox = next;
        }

        // The client first has to hear that it is back.
        next.flushLater();
    }

    /**
     * Relays a member's frame to this session, holding stale movement while its connection does
     * not read.
     * @param frame The frame.
     */

    public void submit(RelayFrame frame) {
        Outbox current;

        // A resume takes along what still waits.
        synchronized (log) {
            current = outbox;
            current.add(frame);
        }

        current.flush();
    }

    /**
     * Counts a RELAY packet from the client. The client sends again what is not counted, so a resume
     * must never come between the check and the count.
     * @param channel The connection it came on.
     * @return Whether the session is still on that connection.
     */

    public boolean receive(Channel channel) {
        synchronized (log) {
            // A superseded connection must not relay for the session.
            if (!session.isOn(channel)) return false;

            log.countReceived();

            return true;
        }
    }

    /**
     * Sends what was held, once the connection reads again.
     */

    public void drain() {
        outbox.drain();
    }

    /**
     * Spends one frame this session sends.
     * @param frame One relay, before the party checks its contents.
     * @param stamped Whether it came with the movement.
     * @return The reason to refuse it, or null when within budget.
     */

    public DropReason take(RelayFrame frame, boolean stamped) {
        return budget.take(frame, stamped);
    }

    /**
     * @return What this session's connection may still lose.
     */

    public ReplayLog getLog() {
        return log;
    }

    /**
     * @return This session's relay counters.
     */

    public RelayStats getStats() {
        return stats;
    }
}
