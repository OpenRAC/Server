package com.openrac.server.net.datagrams;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.socket.DatagramPacket;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.values.VoiceStatus;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.ServerKeys;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.ConnectionConstants;
import com.openrac.server.system.constants.DatagramConstants;
import com.openrac.server.system.constants.RepeatConstants;
import com.openrac.server.system.constants.VoiceConstants;

import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.function.Supplier;

/**
 * One session's encrypted UDP link: its keys, the endpoint the client bound and the proof that the
 * way back to it works. The UDP loop owns the replay windows, endpoint changes and probes. State
 * sends can also come from TCP, so everything that sends or moves the endpoint takes this link's
 * own lock, which guards the outgoing nonce counters as well.
 */

public final class SecureLink {
    private static final SecureRandom random = new SecureRandom();

    private final int session;
    private final int generation = random.nextInt();
    private final boolean voice;
    private final boolean state;
    private final boolean repeats;
    private final DatagramCipher cipher = new DatagramCipher();

    private final long[] sent = new long[Opcodes.Datagram.values().length]; // The last number used, by kind.
    private final ReplayWindow[] received = new ReplayWindow[sent.length];
    private final FrameWindow frames = new FrameWindow();

    // Where the client is, proven for the uplink by its binds.
    private InetSocketAddress address;
    private long boundAt;
    private boolean listening;

    // Whether datagrams reach it, proven by the echo of a probe.
    private Channel path;
    private long confirmedAt;
    private int challenge; // Zero while none is outstanding.
    private long challengedAt;

    private long statusAt; // The last voice status sent.

    /**
     * Creates the link state for one session.
     * @param session The session id the link belongs to.
     * @param voice Whether the client negotiated voice.
     * @param state Whether the client negotiated relay state.
     * @param repeats Whether relay state is repeated until it is confirmed.
     */

    private SecureLink(int session, boolean voice, boolean state, boolean repeats) {
        this.session = session;
        this.voice = voice;
        this.state = state;
        this.repeats = repeats;

        for (int kind = 0; kind < received.length; kind++) received[kind] = new ReplayWindow();
    }

    /**
     * Sends the client its keys and starts a new link, after a verified login or a new TLS connection.
     * @param client The session to offer secure UDP to.
     */

    public static void offer(Session client) {
        // Secure UDP needs the extension and an install id.
        if (!client.getClient().hasExtension(CapabilityConstants.EXT_SECURE_UDP) || client.getInstallId().isEmpty()) return;

        ServerKey key = ServerKeys.forChannel(client.getChannel());

        // The keys only travel over a secure channel.
        if (key == null || !key.secure(client.getChannel())) return;

        SecureLink link = new SecureLink(client.getId(), client.canChat() && client.getClient().hasExtension(CapabilityConstants.EXT_VOICE),
                client.getClient().hasExtension(CapabilityConstants.EXT_RELAY_STATE), canRepeat(client, RepeatConstants.STATE_REPEATS));

        client.getDatagrams().setSecure(link);
        client.send(link.describe());
    }

    /**
     * @return The packet that hands the client its keys.
     */

    private OutgoingPacket describe() {
        OutgoingPacket packet = new OutgoingPacket(Packets.SECURE_UDP.ordinal());

        packet.writeUnsignedByte(NetworkConstants.SECURE_DATAGRAM_VERSION);

        // Advertise only the extensions this client negotiated.
        packet.writeInt(CapabilityConstants.EXT_SECURE_UDP | (voice ? CapabilityConstants.EXT_VOICE : 0) | (state ? CapabilityConstants.EXT_RELAY_STATE : 0)
                | (repeats ? CapabilityConstants.EXT_STATE_REPEAT : 0));
        packet.writeInt(session);
        packet.writeInt(ConnectionConstants.PORT);
        packet.writeInt(generation);
        packet.writeBytes(cipher.getIncomingKey());
        packet.writeBytes(cipher.getOutgoingKey());

        return packet;
    }

    /**
     * Decrypts one datagram, once. A bind must also be newer than every bind before it.
     * @param header The datagram's header.
     * @param wire The whole datagram.
     * @param body Receives the plain body.
     * @return Whether the datagram is authentic and new.
     */

    public boolean open(SecureHeader header, ByteBuf wire, ByteBuf body) {
        // Only the client's own keys open it.
        if (!cipher.decrypt(header, wire, body)) return false;

        ReplayWindow window = received[header.kind().ordinal()];

        // A late bind would move the endpoint back.
        if (header.kind() == Opcodes.Datagram.BIND && header.sequence() <= window.getHighest()) return false;

        return window.accept(header.sequence());
    }

    /**
     * Applies an authenticated bind: moves the endpoint when the address changed and echoes the sequence.
     * @param udp The UDP channel the bind arrived on.
     * @param from The sender's address.
     * @param sequence The bind's sequence number.
     * @param listen The listen flag byte.
     * @param now The receive time in nanoseconds.
     */

    public synchronized void bind(Channel udp, InetSocketAddress from, long sequence, int listen, long now) {
        // Only one bit of the flag byte is defined.
        if ((listen & ~1) != 0) return;

        // Rebinds must be spaced, unless they stop listening.
        if (address != null && now - boundAt < DatagramConstants.BIND_INTERVAL_NANOS && (listen != 0 || !listening)) return;

        // A new source address invalidates the confirmed path.
        if (!from.equals(address)) {
            Log.debug("Secure UDP bind session=" + session + " moved=" + (address != null) + ".");
            path = null;
            challenge = 0;
            address = from;
        }

        boundAt = now;
        listening = listen == 1 && voice;
        send(udp, Opcodes.Datagram.BIND, ByteBuffer.allocate(Long.BYTES).putLong(sequence).array());
    }

    /**
     * Checks the echo of the last probe and issues a new one. A bind proves the uplink only, so the
     * downlink needs an echo of a recent, single-use probe.
     * @param udp The UDP channel the probe arrived on.
     * @param body The probe, a serial and the echoed challenge.
     * @param now The receive time in nanoseconds.
     * @return The nanoseconds from the last challenge to its echo, or -1 when this was none.
     */

    public synchronized long probe(Channel udp, byte[] body, long now) {
        // A flood of probes must not make a flood of answers.
        if (challenge != 0 && now - challengedAt < DatagramConstants.PROBE_INTERVAL_NANOS) return -1;

        ByteBuffer message = ByteBuffer.wrap(body);
        boolean echoed = challenge != 0 && message.getInt(Integer.BYTES) == challenge && now - challengedAt < DatagramConstants.PATH_LIFETIME_NANOS;
        long roundTrip = echoed ? now - challengedAt : -1;

        // Only a matching, recent echo confirms the downlink.
        if (echoed) {
            // Log only when the path is new or had lapsed.
            if (!isConfirmed(now)) Log.debug("Relay state confirmed session=" + session + ".");

            path = udp;
            confirmedAt = challengedAt;
        }

        // Zero means no challenge is outstanding.
        do challenge = random.nextInt(); while (challenge == 0);

        challengedAt = now;

        // Skip building the message unless verbose logging is on.
        if (Log.isVerbose()) Log.verbose("Relay probe session=" + session + " serial=" + Integer.toUnsignedString(message.getInt(0))
                + " echo=" + echoed + " confirmed=" + isConfirmed(now) + ".");

        message.putInt(Integer.BYTES, challenge);
        send(udp, Opcodes.Datagram.STATE, body);

        return roundTrip;
    }

    /**
     * Sends one authenticated status code, at most once per feedback interval.
     * @param udp The UDP channel to send on.
     * @param now The current time in nanoseconds.
     * @param code The feedback code.
     */

    public void sendStatus(Channel udp, long now, VoiceStatus code) {
        // A talking player sends dozens of frames a second.
        if (statusAt != 0 && now - statusAt < VoiceConstants.STATUS_INTERVAL_NANOS) return;

        statusAt = now;
        send(udp, Opcodes.Datagram.STATUS, new byte[] { (byte) code.ordinal() });
    }

    /**
     * Sends relay state over the confirmed UDP path. Repeated movement also tries it when only a few
     * probes were lost, as its queue takes TCP too when no ack comes.
     * @param body Builds the stamped envelope or the bundle, only once the path is known to work.
     * @param now The current time in nanoseconds.
     * @return False when the caller must send the same stamped envelope via the TCP outbox.
     */

    public synchronized boolean sendState(Supplier<byte[]> body, long now) {
        return canSendState(now) && send(path, Opcodes.Datagram.STATE, body.get());
    }

    /**
     * Encrypts and sends one datagram the server wrote itself.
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

    /**
     * Encrypts and sends one datagram, reserving a new nonce even if the socket refuses the write.
     * Voice is not flushed, as its caller sends one frame to many.
     * @param udp The UDP channel to send on.
     * @param kind The datagram kind.
     * @param body The plain payload, which stays the caller's.
     * @return True when the datagram was handed to the socket.
     */

    public synchronized boolean send(Channel udp, Opcodes.Datagram kind, ByteBuf body) {
        int size = NetworkConstants.SECURE_DATAGRAM_OVERHEAD + body.readableBytes();

        // Nowhere to send it, no number left for it, or no room.
        if (address == null || sent[kind.ordinal()] == Long.MAX_VALUE || !udp.isActive() || !udp.isWritable()
                || size > NetworkConstants.MAX_DATAGRAM_LENGTH) return false;

        SecureHeader header = new SecureHeader(kind, session, generation, ++sent[kind.ordinal()]);
        ByteBuf wire = udp.alloc().ioBuffer(size, size);
        header.write(wire);

        // A datagram that was not finished still belongs to us.
        if (!cipher.encrypt(header, body, wire)) {
            wire.release();
            return false;
        }

        DatagramPacket packet = new DatagramPacket(wire, address);
        ChannelFuture write = kind == Opcodes.Datagram.VOICE ? udp.write(packet) : udp.writeAndFlush(packet);

        return write.cause() == null;
    }

    /**
     * Takes one voice frame, if the client listens and is within its rate.
     * @param now The receive time in nanoseconds.
     * @return Whether the frame may be routed.
     */

    public boolean takeVoice(long now) {
        return isListening(now) && frames.take(now);
    }

    /**
     * @param header A datagram's header.
     * @return Whether it was sent over this link and carries what the client negotiated.
     */

    public boolean isFor(SecureHeader header) {
        // Each kind past the bind was negotiated on its own.
        boolean negotiated = switch (header.kind()) {
            case VOICE -> voice;
            case STATE -> state;
            case BIND, STATUS -> true;
        };

        return negotiated && header.generation() == generation;
    }

    /**
     * @param from A datagram's sender.
     * @param now The receive time in nanoseconds.
     * @return Whether the client bound that address and still keeps it bound.
     */

    public boolean isBoundTo(InetSocketAddress from, long now) {
        return from.equals(address) && now - boundAt < DatagramConstants.BIND_LIFETIME_NANOS;
    }

    /**
     * @param now Monotonic clock in nanoseconds.
     * @return Whether movement may use the proven downlink.
     */

    public synchronized boolean isConfirmed(long now) {
        return path != null && now - confirmedAt < DatagramConstants.PATH_LIFETIME_NANOS;
    }

    /**
     * @param now The current time in nanoseconds.
     * @return Whether relay state can go over UDP: the path is proven and the bind is fresh.
     */

    public synchronized boolean canSendState(long now) {
        boolean usable = isConfirmed(now) || hasRepeats() && path != null && now - confirmedAt < DatagramConstants.TRY_LIFETIME_NANOS;

        return usable && now - boundAt < DatagramConstants.BIND_LIFETIME_NANOS;
    }

    /**
     * @return The socket its datagrams leave by, or null before the path was proven.
     */

    public synchronized Channel getPath() {
        return path;
    }

    /**
     * @param now The current time in nanoseconds.
     * @return Whether the client listens to voice and its bind is still fresh.
     */

    public boolean isListening(long now) {
        return listening && now - boundAt < DatagramConstants.BIND_LIFETIME_NANOS;
    }

    /**
     * @return Whether TLS negotiated RELAY_STATE, independent of the voice subscription.
     */

    public boolean hasState() {
        return state;
    }

    /**
     * @param client A session that wants secure UDP.
     * @param enabled Whether the operator allows repeats.
     * @return Whether its movement is repeated until it is confirmed.
     */

    static boolean canRepeat(Session client, boolean enabled) {
        return enabled && client.getClient().hasExtension(CapabilityConstants.EXT_RELAY_STATE)
                && client.getClient().hasExtension(CapabilityConstants.EXT_STATE_REPEAT);
    }

    /**
     * @return Whether both sides repeat movement until it is confirmed.
     */

    public boolean hasRepeats() {
        return repeats;
    }

    /**
     * @return Whether the client negotiated voice.
     */

    public boolean hasVoice() {
        return voice;
    }
}
