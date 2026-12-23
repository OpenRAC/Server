package com.openrac.server.net;

import com.openrac.identity.ServerKey;
import com.openrac.identity.ServerKeys;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.server.Constants;
import com.openrac.server.Session;
import com.openrac.server.SessionRegistry;
import com.openrac.server.net.packets.game.in.IncomingRelayPacket;
import com.openrac.utils.logger.Log;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.socket.DatagramPacket;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * The UDP loop owns replay windows, endpoint changes and probes. State sends can also come from
 * TCP, so they share the bind lock and the same outgoing nonce counter with the UDP loop.
 */
public final class SecureDatagram {
    static final int MAGIC = 0xd5524143;
    static final int VERSION = 1;
    static final int HEADER = 22;
    static final int OVERHEAD = HEADER + 16;
    public static final int MAX_STATE_PAYLOAD = NetworkConstants.MAX_DATAGRAM_LENGTH - OVERHEAD - 12;
    private static final long PATH_TIMEOUT = 2_000_000_000L;
    private static final SecureRandom random = new SecureRandom();
    private final int session;
    private final int generation = random.nextInt();
    private final boolean voice;
    private final boolean state;
    private Channel path;
    private int challenge;
    private long issued;
    private long confirmed;
    private final SecretKeySpec incoming = key();
    private final SecretKeySpec outgoing = key();
    private Cipher encrypt;
    private final ByteBuffer nonce = ByteBuffer.allocate(12);
    private final long[] sent = new long[4];
    private final Window[] seen = {new Window(), new Window(), new Window(), new Window()};
    private final long[] arrivals = new long[30];
    private int next;
    private int count;
    private InetSocketAddress address;
    private long bound;
    private long feedback;
    private boolean listening;

    /**
     * Creates the link state for one session.
     * @param session The session id the link belongs to.
     * @param voice Whether the client negotiated voice.
     * @param state Whether the client negotiated relay state.
     */

    private SecureDatagram(int session, boolean voice, boolean state) {
        this.session = session;
        this.voice = voice;
        this.state = state;
    }

    /**
     * Sends the client its keys and starts a new link, after a verified login or a new TLS connection.
     * @param client The session to offer secure UDP to.
     */

    public static void offer(Session client) {
        // Secure UDP needs the extension and an install id.
        if ((client.extensions() & NetworkConstants.EXT_SECURE_UDP) == 0 || client.getInstallId().isEmpty()) return;
        ServerKey key = ServerKeys.forChannel(client.getChannel());

        // The keys only travel over a secure channel.
        if (key == null || !key.secure(client.getChannel())) return;

        boolean voice = client.canChat() && (client.extensions() & NetworkConstants.EXT_VOICE) != 0;
        boolean state = (client.extensions() & NetworkConstants.EXT_RELAY_STATE) != 0;
        SecureDatagram link = new SecureDatagram(client.getId(), voice, state);
        OutgoingPacket packet = new OutgoingPacket(Packets.SECURE_UDP.ordinal());
        packet.writeUnsignedByte(VERSION);

        // Advertise only the extensions this client negotiated.
        packet.writeInt(NetworkConstants.EXT_SECURE_UDP | (voice ? NetworkConstants.EXT_VOICE : 0)
                | (state ? NetworkConstants.EXT_RELAY_STATE : 0));
        packet.writeInt(link.session);
        packet.writeInt(Constants.PORT);
        packet.writeInt(link.generation);
        packet.writeBytes(link.incoming.getEncoded());
        packet.writeBytes(link.outgoing.getEncoded());
        client.setDatagrams(link);
        client.send(packet);
    }

    /**
     * Handles one datagram. Only authenticated, strictly newer binds move an endpoint, and media never changes it.
     * @param udp The UDP channel the datagram arrived on.
     * @param from The sender's address.
     * @param wire The raw datagram bytes.
     * @param now The receive time in nanoseconds.
     */

    public static void receive(Channel udp, InetSocketAddress from, byte[] wire, long now) {
        ByteBuf borrowed = Unpooled.wrappedBuffer(wire);
        try {
            receive(udp, from, borrowed, now);
        } finally {
            borrowed.release();
        }
    }

    /** Parse the common header before any registry lookup or cryptographic work. */
    record Header(Opcodes.Datagram kind, int id, int generation, long sequence) {
        static Header read(ByteBuf wire) {
            int size = wire.readableBytes();
            int at = wire.readerIndex();
            if (size < OVERHEAD || size > NetworkConstants.MAX_DATAGRAM_LENGTH || wire.getInt(at) != MAGIC
                    || wire.getByte(at + 4) != VERSION) return null;
            Opcodes.Datagram kind = Opcodes.Datagram.get(wire.getUnsignedByte(at + 5));
            long sequence = wire.getLong(at + 14);
            if (sequence <= 0 || kind == null) return null;
            boolean valid = switch (kind) {
                case BIND -> size == OVERHEAD + 1;
                case VOICE -> size <= 400 - Integer.BYTES && size > OVERHEAD + 8;
                case STATE -> size == OVERHEAD + 8 || size >= OVERHEAD + 16;
                default -> false;
            };
            return valid ? new Header(kind, wire.getInt(at + 6), wire.getInt(at + 10), sequence) : null;
        }
    }

    static void receive(Channel udp, InetSocketAddress from, ByteBuf wire, long now) {
        Header header = Header.read(wire);
        if (header == null) return;
        Opcodes.Datagram kind = header.kind;
        Session sender = SessionRegistry.get(header.id);
        SecureDatagram link = sender == null ? null : sender.datagrams();
        if (link == null || sender.isAway() || header.generation != link.generation
                || kind == Opcodes.Datagram.VOICE && !link.voice || kind == Opcodes.Datagram.STATE && !link.state) return;

        int length = wire.readableBytes() - OVERHEAD;
        int at = wire.readerIndex();
        // Leave room for the authenticated sender ahead of the voice payload.
        int offset = kind == Opcodes.Datagram.VOICE ? Integer.BYTES : 0;
        ByteBuf body = udp.alloc().heapBuffer(length + offset, length + offset);
        try {
            Cipher decrypt = Cipher.getInstance("ChaCha20-Poly1305");
            decrypt.init(Cipher.DECRYPT_MODE, link.incoming, new IvParameterSpec(
                    ByteBuffer.allocate(12).putInt(kind.ordinal()).putLong(header.sequence).array()));
            decrypt.updateAAD(wire.nioBuffer(at, HEADER));
            int count = decrypt.doFinal(wire.nioBuffer(at + HEADER, wire.readableBytes() - HEADER), body.nioBuffer(offset, length));
            if (count != length) return;
            body.writerIndex(offset + length);
            Window window = link.seen[kind.ordinal()];
            if (kind == Opcodes.Datagram.BIND && header.sequence <= window.high || !window.accept(header.sequence)) return;
            if (link != sender.datagrams()) return;
            if (kind == Opcodes.Datagram.BIND) link.bind(udp, from, header.sequence, body.getByte(0), now);
            else if (!from.equals(link.address) || now - link.bound >= 6_000_000_000L) drop(header.id, "binding");
            else if (kind == Opcodes.Datagram.STATE) {
                sender.touch();
                byte[] state = new byte[length];
                body.readBytes(state);
                relayState(udp, sender, state, now);
            } else if (link.listening(now) && link.allow(now)) {
                sender.touch();
                body.setInt(0, sender.getId());
                VoiceRouter.route(udp, sender, link, body, now);
            } else drop(header.id, "voice-or-rate");
        } catch (GeneralSecurityException invalid) {
            // Invalid tags cannot be attributed to the claimed sender.
            drop(header.id, "authentication");
        } finally {
            body.release();
        }
    }

    /**
     * Sends one authenticated status code, at most once per feedback interval.
     * @param udp The UDP channel to send on.
     * @param now The current time in nanoseconds.
     * @param code The feedback code.
     */

    void status(Channel udp, long now, Opcodes.VoiceStatus code) {
        // Throttle status feedback to one per 400 ms.
        if (feedback != 0 && now - feedback < 400_000_000L) return;
        feedback = now;
        send(udp, Opcodes.Datagram.STATUS, new byte[]{(byte) code.ordinal()});
    }

    /**
     * Encrypts and sends one datagram, reserving a new nonce even if the socket refuses the write.
     * @param udp The UDP channel to send on.
     * @param kind The datagram kind.
     * @param body The plain payload.
     * @return True when the datagram was handed to the socket.
     */

    private boolean send(Channel udp, Opcodes.Datagram kind, byte[] body) {
        ByteBuf buffer = Unpooled.wrappedBuffer(body);
        try {
            return send(udp, kind, buffer);
        } finally {
            buffer.release();
        }
    }

    synchronized boolean send(Channel udp, Opcodes.Datagram kind, ByteBuf body) {
        int size = body.readableBytes();
        if (address == null || sent[kind.ordinal()] == Long.MAX_VALUE || !udp.isActive() || !udp.isWritable()
                || size > NetworkConstants.MAX_DATAGRAM_LENGTH - OVERHEAD) return false;

        long sequence = ++sent[kind.ordinal()];
        ByteBuf wire = udp.alloc().ioBuffer(OVERHEAD + size, OVERHEAD + size);
        boolean transferred = false;
        try {
            wire.writeInt(MAGIC).writeByte(VERSION).writeByte(kind.ordinal()).writeInt(session).writeInt(generation).writeLong(sequence);
            // The send lock owns the cipher, nonce scratch and sequence counters.
            if (encrypt == null) encrypt = Cipher.getInstance("ChaCha20-Poly1305");
            nonce.clear().putInt(kind.ordinal()).putLong(sequence);
            encrypt.init(Cipher.ENCRYPT_MODE, outgoing, new IvParameterSpec(nonce.array()));
            encrypt.updateAAD(wire.nioBuffer(0, HEADER));
            int count = encrypt.doFinal(body.nioBuffer(), wire.nioBuffer(HEADER, size + 16));
            if (count != size + 16) return false;
            wire.writerIndex(HEADER + count);
            DatagramPacket packet = new DatagramPacket(wire, address);
            io.netty.channel.ChannelFuture sentPacket = kind == Opcodes.Datagram.VOICE ? udp.write(packet) : udp.writeAndFlush(packet);
            transferred = true;
            return sentPacket.cause() == null;
        } catch (GeneralSecurityException failed) {
            encrypt = null;
            drop(session, "encryption");
            return false;
        } finally {
            if (!transferred) wire.release();
        }
    }

    /**
     * Sends a relay state envelope over the confirmed UDP path.
     * @param body The stamped envelope.
     * @param now The current time in nanoseconds.
     * @return False when the caller must send the same stamped envelope via the TCP outbox.
     */

    public synchronized boolean sendState(byte[] body, long now) {
        // The path must be confirmed and freshly bound.
        if (path == null || now - confirmed >= PATH_TIMEOUT || now - bound >= 6_000_000_000L) return false;

        return send(path, Opcodes.Datagram.STATE, body);
    }

    /**
     * Creates a random ChaCha20 key.
     * @return The new key.
     */

    private static SecretKeySpec key() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        SecretKeySpec result = new SecretKeySpec(bytes, "ChaCha20");
        Arrays.fill(bytes, (byte) 0);
        return result;
    }

    /**
     * Applies an authenticated bind: moves the endpoint when the address changed and echoes the sequence.
     * @param udp The UDP channel the bind arrived on.
     * @param from The sender's address.
     * @param sequence The bind's sequence number.
     * @param listen The listen flag byte.
     * @param now The receive time in nanoseconds.
     */

    private synchronized void bind(Channel udp, InetSocketAddress from, long sequence, int listen, long now) {
        // Reject bad flags, and rebinds within 100 ms unless they stop listening.
        if ((listen & ~1) != 0 || (address != null && now - bound < 100_000_000L && (listen != 0 || !listening))) return;

        // A new source address invalidates the confirmed path.
        if (!from.equals(address)) {
            Log.debug("Secure UDP bind session=" + session + " moved=" + (address != null) + ".");
            path = null;
            challenge = 0;
            address = from;
        }
        bound = now;
        listening = listen == 1 && voice;
        send(udp, Opcodes.Datagram.BIND, ByteBuffer.allocate(8).putLong(sequence).array());
    }

    /**
     * Checks the echo of the last probe and issues a new one. A bind proves the uplink only, so the
     * downlink needs an echo of a recent, single-use probe.
     * @param udp The UDP channel the probe arrived on.
     * @param body The probe, a serial and the echoed challenge.
     * @param now The receive time in nanoseconds.
     */

    private synchronized void probe(Channel udp, byte[] body, long now) {
        // Issue at most one challenge per 100 ms.
        if (challenge != 0 && now - issued < 100_000_000L) return;
        ByteBuffer message = ByteBuffer.wrap(body);
        boolean echoed = challenge != 0 && message.getInt(4) == challenge && now - issued < PATH_TIMEOUT;

        // Only a matching, recent echo confirms the downlink.
        if (echoed) {
            // Log only when the path is new or had lapsed.
            if (path == null || now - confirmed >= PATH_TIMEOUT) Log.debug("Relay state confirmed session=" + session + ".");
            Session sender = SessionRegistry.get(session);
            // Echo timing includes the client's probe scheduling interval.
            if (sender != null && sender.datagrams() == this) sender.metrics.echo((int) ((now - issued) / 1_000_000));
            path = udp;
            confirmed = issued;
        }

        // Zero means no challenge is outstanding.
        do {
            challenge = random.nextInt();
        } while (challenge == 0);
        issued = now;

        // Skip building the message unless verbose logging is on.
        if (Log.isVerbose()) Log.verbose("Relay probe session=" + session + " serial=" + Integer.toUnsignedString(message.getInt(0))
                + " echo=" + echoed + " confirmed=" + (path != null && now - confirmed < PATH_TIMEOUT) + ".");
        message.putInt(4, challenge);
        send(udp, Opcodes.Datagram.STATE, body);
    }

    /**
     * Routes an authenticated state datagram: a probe echo or a relay envelope.
     * @param udp The UDP channel it arrived on.
     * @param sender The session that sent it.
     * @param body The decrypted payload.
     * @param now The receive time in nanoseconds.
     */

    private static void relayState(Channel udp, Session sender, byte[] body, long now) {
        SecureDatagram link = sender.datagrams();

        // Eight bytes is a probe, anything longer is an envelope.
        if (body.length == 8) link.probe(udp, body, now);
        else IncomingRelayPacket.datagram(sender, link, body, now);
    }

    /**
     * Applies the voice rate limit as a sliding second, including short bursts across a wall-clock boundary.
     * @param now The current time in nanoseconds.
     * @return True when the datagram is within the rate limit.
     */

    private boolean allow(long now) {
        // A full ring inside one second means over the limit.
        if (count == arrivals.length && now - arrivals[next] < 1_000_000_000L) return false;
        arrivals[next] = now;
        next = (next + 1) % arrivals.length;

        // The count grows until the ring is full.
        if (count < arrivals.length) count++;
        return true;
    }

    /**
     * Count only authenticated drops.
     * @param id The session id the datagram claimed.
     * @param reason Why it was dropped.
     */

    private static void drop(int id, String reason) {
        // Unauthenticated input cannot be attributed to the claimed sender.
        if (reason.equals("voice-or-rate") || reason.equals("binding")) {
            Session sender = SessionRegistry.get(id);
            if (sender != null) sender.getStats().reject(sender, "UDP", reason);
        }
    }

    /**
     * @param now Monotonic clock in nanoseconds.
     * @return Whether movement may use the proven downlink.
     */

    public synchronized boolean confirmed(long now) {
        return path != null && now - confirmed < PATH_TIMEOUT;
    }

    /**
     * @return Whether TLS negotiated RELAY_STATE, independent of the voice subscription.
     */

    public boolean state() {
        return state;
    }

    /**
     * @return Whether the client negotiated voice.
     */

    boolean voice() {
        return voice;
    }

    /**
     * @param now The current time in nanoseconds.
     * @return Whether the client listens to voice and its bind is still fresh.
     */

    boolean listening(long now) {
        return listening && now - bound < 6_000_000_000L;
    }

    /**
     * Accepts reordered packets once. Advances only after successful authentication.
     */

    static final class Window {
        private long high;
        private long mask;

        /**
         * Records a sequence number if it is new and inside the window.
         * @param sequence The sequence number to check.
         * @return True when the sequence was not seen before.
         */

        boolean accept(long sequence) {
            // Sequence zero is never valid.
            if (sequence <= 0) return false;

            // A newer sequence slides the window forward.
            if (sequence > high) {
                long shift = sequence - high;

                // A jump past the window width clears all history.
                mask = shift >= 64 ? 1 : (mask << shift) | 1;
                high = sequence;
                return true;
            }
            long age = high - sequence;

            // Too old or already seen sequences are rejected.
            if (age >= 64 || (mask & (1L << age)) != 0) return false;
            mask |= 1L << age;
            return true;
        }
    }
}
