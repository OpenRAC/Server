package com.openrac.server.net.api;

import java.util.concurrent.atomic.LongAdder;

/** Adds up what every game connection and the datagram socket carried since the last sample. */

final class ByteCounter {

    private final LongAdder incoming = new LongAdder();
    private final LongAdder outgoing = new LongAdder();

    // The socket's totals at the last sample.
    private DatagramTraffic socket;
    private long received;
    private long sent;

    /**
     * Counts bytes that arrived on a game connection.
     * @param bytes The number of bytes.
     */

    void addIncoming(long bytes) {
        incoming.add(bytes);
    }

    /**
     * Counts bytes sent on a game connection.
     * @param bytes The number of bytes.
     */

    void addOutgoing(long bytes) {
        outgoing.add(bytes);
    }

    /**
     * Adds what the datagram socket carried since the last call. A socket seen for the first time
     * only sets the baseline.
     * @param traffic The open socket's counter, or null without one.
     */

    void addDatagrams(DatagramTraffic traffic) {
        // Without a socket there is nothing to compare with.
        if (traffic != null) {
            long read = traffic.getIncoming();
            long written = traffic.getOutgoing();

            // Totals of another socket cannot be compared.
            if (socket == traffic) {
                incoming.add(read - received);
                outgoing.add(written - sent);
            }

            received = read;
            sent = written;
        }

        socket = traffic;
    }

    /**
     * Forgets everything counted so far.
     */

    void clear() {
        socket = null;
        incoming.reset();
        outgoing.reset();
    }

    /**
     * Takes the received bytes and starts again from zero.
     * @return The bytes received since the last call.
     */

    long takeIncoming() {
        return incoming.sumThenReset();
    }

    /**
     * Takes the sent bytes and starts again from zero.
     * @return The bytes sent since the last call.
     */

    long takeOutgoing() {
        return outgoing.sumThenReset();
    }
}
