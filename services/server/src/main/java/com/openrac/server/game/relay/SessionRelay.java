package com.openrac.server.game.relay;

import io.netty.channel.Channel;

import com.openrac.server.game.session.Session;

/**
 * One session's end of the relay: what it may still send, what waits for it while its connection
 * does not read, and the counters of both. A resume replaces the outbox with the connection, so
 * that is volatile; the budget has a lock of its own and the counters are atomic.
 */

public final class SessionRelay {
    private final Session session;
    private final RelayBudget budget = new RelayBudget();
    private final RelayStats stats = new RelayStats();

    private volatile Outbox outbox; // Replaced with the channel.

    /**
     * Starts on the session's first connection.
     * @param session The session.
     * @param channel The connection it is on.
     */

    public SessionRelay(Session session, Channel channel) {
        this.session = session;
        this.outbox = new Outbox(channel, session);
    }

    /**
     * Follows the session to a new connection. What waited for the old one is lost with it.
     * @param channel The new connection.
     */

    public void rebind(Channel channel) {
        outbox = new Outbox(channel, session);
    }

    /**
     * Relays a member's frame to this session, holding stale movement while its connection does
     * not read.
     * @param frame The frame.
     */

    public void submit(RelayFrame frame) {
        // Nothing reaches a connection that has gone.
        if (session.isAway()) {
            stats.drop(DropReason.AWAY, frame, session);
            return;
        }

        outbox.submit(frame);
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
     * @return The reason to refuse it, or null when within budget.
     */

    public DropReason take(RelayFrame frame) {
        return budget.take(frame);
    }

    /**
     * @return This session's relay counters.
     */

    public RelayStats getStats() {
        return stats;
    }
}
