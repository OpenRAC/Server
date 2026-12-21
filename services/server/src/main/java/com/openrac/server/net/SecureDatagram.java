package com.openrac.server.net;

import com.openrac.identity.ServerKey;
import com.openrac.identity.ServerKeys;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.server.Constants;
import com.openrac.server.Session;
import com.openrac.server.SessionRegistry;
import com.openrac.utils.logger.Log;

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
 * A TLS connection owns two independent traffic keys. After publication only the UDP event loop
 * touches addresses, replay windows, send counters and rate budgets. Legacy STATE cannot bind here.
 */
public final class SecureDatagram {
    static final int MAGIC = 0xd5524143;
    static final int VERSION = 1;
    static final int BIND = 0;
    static final int VOICE = 1;
    static final int STATE = 2; // Reserved, no state traffic negotiated yet.
    static final int STATUS = 3;
    static final int HEADER = 22;
    static final int OVERHEAD = HEADER + 16;
    private static final SecureRandom random = new SecureRandom();
    private final int session;
    private final int generation = random.nextInt();
    private final boolean voice;
    private final SecretKeySpec incoming = key();
    private final SecretKeySpec outgoing = key();
    private final long[] sent = new long[4];
    private final Window[] seen = {new Window(), new Window(), new Window(), new Window()};
    private final long[] arrivals = new long[30];
    private int next;
    private int count;
    private InetSocketAddress address;
    private long bound;
    private long feedback;
    private boolean listening;

    private SecureDatagram(int session, boolean voice) {
        this.session = session;
        this.voice = voice;
    }

    private static SecretKeySpec key() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        SecretKeySpec result = new SecretKeySpec(bytes, "ChaCha20");
        Arrays.fill(bytes, (byte) 0);
        return result;
    }

    /** Called after a verified guest or account login, and again on a new TLS connection. */
    public static void offer(Session client) {
        if ((client.extensions() & NetworkConstants.EXT_SECURE_UDP) == 0 || client.getInstallId().isEmpty()) return;
        ServerKey key = ServerKeys.forChannel(client.getChannel());
        if (key == null || !key.secure(client.getChannel())) return;

        boolean voice = client.canChat() && (client.extensions() & NetworkConstants.EXT_VOICE) != 0;
        SecureDatagram link = new SecureDatagram(client.getId(), voice);
        OutgoingPacket packet = new OutgoingPacket(Packets.SECURE_UDP.ordinal());
        packet.writeUnsignedByte(VERSION);
        packet.writeInt(NetworkConstants.EXT_SECURE_UDP | (voice ? NetworkConstants.EXT_VOICE : 0));
        packet.writeInt(link.session);
        packet.writeInt(Constants.PORT);
        packet.writeInt(link.generation);
        packet.writeBytes(link.incoming.getEncoded());
        packet.writeBytes(link.outgoing.getEncoded());
        client.setDatagrams(link);
        client.send(packet);
    }

    static boolean matches(byte[] wire) {
        return wire.length >= 4 && ByteBuffer.wrap(wire).getInt() == MAGIC;
    }

    /** Accept reordered packets once. Advance only after successful authentication. */
    static final class Window {
        private long high;
        private long mask;

        boolean accept(long sequence) {
            if (sequence <= 0) return false;
            if (sequence > high) {
                long shift = sequence - high;
                mask = shift >= 64 ? 1 : (mask << shift) | 1;
                high = sequence;
                return true;
            }
            long age = high - sequence;
            if (age >= 64 || (mask & (1L << age)) != 0) return false;
            mask |= 1L << age;
            return true;
        }
    }

    private static Cipher cipher(int mode, SecretKeySpec key, int kind, long sequence, byte[] wire) throws GeneralSecurityException {
        byte[] nonce = ByteBuffer.allocate(12).putInt(kind).putLong(sequence).array();
        Cipher cipher = Cipher.getInstance("ChaCha20-Poly1305");
        cipher.init(mode, key, new IvParameterSpec(nonce));
        cipher.updateAAD(wire, 0, HEADER);
        return cipher;
    }

    /** Only authenticated, strictly newer binds move an endpoint. Media never changes it. */
    public static void receive(Channel udp, InetSocketAddress from, byte[] wire, long now) {
        if (wire.length < OVERHEAD || wire.length > NetworkConstants.MAX_DATAGRAM_LENGTH) return;
        ByteBuffer header = ByteBuffer.wrap(wire);
        if (header.getInt() != MAGIC || header.get() != VERSION) return;
        int kind = header.get();
        int id = header.getInt();
        int generation = header.getInt();
        long sequence = header.getLong();
        Session sender = SessionRegistry.get(id);
        SecureDatagram link = sender == null ? null : sender.datagrams();
        if (link == null || sender.isAway() || generation != link.generation || sequence <= 0) return;
        boolean valid = kind == BIND ? wire.length == OVERHEAD + 1
                : kind == VOICE && link.voice && wire.length <= 400 - Integer.BYTES && wire.length > OVERHEAD + 8;
        if (!valid) {
            drop(id, "format");
            return;
        }

        byte[] body;
        try {
            body = cipher(Cipher.DECRYPT_MODE, link.incoming, kind, sequence, wire).doFinal(wire, HEADER, wire.length - HEADER);
        } catch (GeneralSecurityException invalid) {
            drop(id, "authentication");
            return;
        }

        Window window = link.seen[kind];
        if ((kind == BIND && sequence <= window.high) || !window.accept(sequence)) {
            drop(id, "replay");
            return;
        }
        if (link != sender.datagrams()) return;
        if (kind == BIND) {
            if ((body[0] & ~1) != 0 || (link.address != null && now - link.bound < 100_000_000L && (body[0] != 0 || !link.listening))) return;
            if (!from.equals(link.address)) Log.debug("Secure UDP bind session=" + id + " moved=" + (link.address != null));
            link.address = from;
            link.bound = now;
            link.listening = body[0] == 1 && link.voice;
            link.send(udp, BIND, ByteBuffer.allocate(8).putLong(sequence).array());
            return;
        }
        if (!from.equals(link.address) || !link.listening(now) || !link.allow(now)) {
            drop(id, "binding-or-rate");
            return;
        }
        VoiceRouter.route(udp, sender, link, body, now);
    }

    /** Sliding second, including short bursts across a wall-clock boundary. */
    private boolean allow(long now) {
        if (count == arrivals.length && now - arrivals[next] < 1_000_000_000L) return false;
        arrivals[next] = now;
        next = (next + 1) % arrivals.length;
        if (count < arrivals.length) count++;
        return true;
    }

    boolean voice() {
        return voice;
    }

    boolean listening(long now) {
        return listening && now - bound < 6_000_000_000L;
    }

    void status(Channel udp, long now, int code) {
        if (feedback != 0 && now - feedback < 400_000_000L) return;
        feedback = now;
        send(udp, STATUS, new byte[]{(byte) code});
    }

    /** Reserve a new nonce even on a failed write. Never wrap a counter or spill onto TCP. */
    void send(Channel udp, int kind, byte[] body) {
        if (address == null || sent[kind] == Long.MAX_VALUE || !udp.isWritable()) return;
        long sequence = ++sent[kind];
        byte[] wire = ByteBuffer.allocate(OVERHEAD + body.length).putInt(MAGIC).put((byte) VERSION).put((byte) kind)
                .putInt(session).putInt(generation).putLong(sequence).array();
        try {
            cipher(Cipher.ENCRYPT_MODE, outgoing, kind, sequence, wire).doFinal(body, 0, body.length, wire, HEADER);
            udp.writeAndFlush(new DatagramPacket(Unpooled.wrappedBuffer(wire), address));
        } catch (GeneralSecurityException failed) {
            drop(session, "encryption");
        }
    }

    private static void drop(int id, String reason) {
        Log.debug("Secure UDP drop session=" + id + " reason=" + reason);
    }
}
