package com.openrac.server.game.session;

import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.socket.DatagramPacket;

import com.openrac.common.net.limits.RateLimit;
import com.openrac.server.net.datagrams.SecureLink;
import com.openrac.server.system.constants.DatagramConstants;
import com.openrac.server.system.constants.RelayConstants;

import java.net.InetSocketAddress;
import java.security.SecureRandom;
import java.util.concurrent.TimeUnit;

/**
 * How datagrams reach one session: the address and token of its plain UDP, and the encrypted link
 * of a client that negotiated one. A datagram loop writes the address and spends the budget;
 * other members' threads read them.
 */

public final class DatagramPath {
    // The token is all that ties a plain datagram to its session.
    private static final SecureRandom random = new SecureRandom();

    private final long token = random.nextLong(); // Proves a datagram came from this session's client.
    private final RateLimit budget = new RateLimit(RelayConstants.DATA_BURST, RelayConstants.DATA_PER_SECOND); // Guarded by its own monitor.

    private volatile InetSocketAddress address; // Null until a valid datagram arrives.
    private volatile long heardAt; // System.nanoTime() of the last valid datagram.
    private volatile SecureLink secure; // Null unless the client negotiated one.

    /**
     * Binds the address the last valid datagram came from.
     * @param sender The address.
     * @param now When that datagram arrived, as System.nanoTime().
     * @return Whether the address is new.
     */

    public boolean bind(InetSocketAddress sender, long now) {
        boolean moved = !sender.equals(address);

        // Most datagrams come from where the last one did.
        if (moved) address = sender;
        heardAt = now;

        return moved;
    }

    /**
     * Forgets the paths of a connection that was replaced, so the new one starts out on TCP.
     */

    void reset() {
        secure = null;
        address = null;
    }

    /**
     * Sends a plain datagram while the bound address is known to work.
     * @param udp The server's datagram channel.
     * @param datagram The encoded STATE datagram.
     * @return Whether it went out, or the same state must go over TCP.
     */

    public boolean send(Channel udp, byte[] datagram) {
        InetSocketAddress target = address;

        // Blocked UDP never binds, and a quiet one may have broken.
        if (target == null || System.nanoTime() - heardAt > getTimeout()) return false;

        udp.writeAndFlush(new DatagramPacket(Unpooled.wrappedBuffer(datagram), target));
        return true;
    }

    /**
     * Spends one state datagram of the client's budget.
     * @return Whether the datagram is within the limit.
     */

    public boolean take() {
        // A client that moves can reach two loops.
        synchronized (budget) {
            return budget.take();
        }
    }

    /**
     * @param now The time, as System.nanoTime().
     * @return Whether either path carries datagrams at the moment.
     */

    boolean isActive(long now) {
        SecureLink link = secure;

        return link != null && link.isConfirmed(now) || address != null && now - heardAt < getTimeout();
    }

    /**
     * @return How long a plain path may stay quiet, in nanoseconds.
     */

    private static long getTimeout() {
        return TimeUnit.SECONDS.toNanos(DatagramConstants.UDP_TIMEOUT_SECONDS);
    }

    /**
     * @return The secret token the client puts in each datagram.
     */

    public long getToken() {
        return token;
    }

    /**
     * @return Whether a plain datagram has bound an address.
     */

    public boolean isBound() {
        return address != null;
    }

    /**
     * @return The current traffic keys and UDP loop state, or null.
     */

    public SecureLink getSecure() {
        return secure;
    }

    /**
     * @return Whether the link negotiated stamped movement.
     */

    public boolean hasState() {
        SecureLink link = secure;

        return link != null && link.hasState();
    }

    /**
     * @param secure Fresh traffic keys, or null when this TLS connection ends.
     */

    public void setSecure(SecureLink secure) {
        this.secure = secure;
    }
}
