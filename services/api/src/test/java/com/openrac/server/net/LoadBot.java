package com.openrac.server.net;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Opcodes.Datagram;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.out.AccountPacket;
import com.openrac.common.net.packets.out.HelloPacket;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.net.packets.out.RelayPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.utils.auth.PlayerKeys;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.StandardProtocolFamily;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.DatagramChannel;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;

/** One loopback client. Every connection negotiates its own keys and subscribes to its party. */

final class LoadBot implements AutoCloseable {
    private static final String FAMILY = "rac3-60-1";
    private static final int MASK = CapabilityConstants.EXT_SECURE_UDP | CapabilityConstants.EXT_VOICE | CapabilityConstants.EXT_RELAY_STATE;
    private static final int[] WIDE_SETTINGS = {740, 748}; // Of older servers, and past sixteen players.
    // One 440 Hz mono tone, 40 ms at 24 kbit/s.
    private static final byte[] tone = Base64.getDecoder().decode("e0IBgaiwNgifwgHWbvff+toCWvP0lp7SiSoJleSHQvkGcEg9rXfH8KmnSRdXMf0IjEBxp7G5"
            + "3gmK4W3cBKcZBC8kCFDjQ0l/kDkgoz5fiZVjSe9GewDKMNzofKdrYFzNCNYB1ru4rZH7hcXvEUpV7xK3KYalLV4A");
    private final SSLSocket tcp;
    private final DataInputStream input;
    private final DataOutputStream output;
    private final DatagramChannel udp;
    private final ByteBuffer buffer = ByteBuffer.allocate(NetworkConstants.MAX_DATAGRAM_LENGTH + 1);
    private final long[] sequence = new long[Datagram.values().length];
    private final int width;
    private final int extensions;
    private SecretKeySpec sending;
    private SecretKeySpec receiving;
    private int link;
    private int revision;
    private int generation;
    private int echo;
    private int probe;
    private int frame;
    private int audio;

    final Set<Integer> sources = new HashSet<>();
    int id;
    int origin;
    int target;
    boolean speaker;
    LoadStream stream; // Null unless the bot plays recorded movement.

    LoadBot(SSLContext tls, int port, Selector selector, int width) throws Exception {
        this(tls, new InetSocketAddress("127.0.0.1", port), selector, width, MASK);
    }

    LoadBot(SSLContext tls, InetSocketAddress server, Selector selector, int width, int extensions) throws Exception {
        this.width = width;
        this.extensions = extensions;
        tcp = (SSLSocket) tls.getSocketFactory().createSocket(server.getAddress(), server.getPort());

        try {
            tcp.setTcpNoDelay(true);
            tcp.setSoTimeout(8000);
            tcp.startHandshake();
            input = new DataInputStream(tcp.getInputStream());
            output = new DataOutputStream(tcp.getOutputStream());
            udp = DatagramChannel.open(StandardProtocolFamily.INET);
        } catch (IOException | RuntimeException failure) {
            tcp.close();
            throw failure;
        }

        try {
            udp.connect(server);
            udp.configureBlocking(false);
            udp.register(selector, SelectionKey.OP_READ, this);
        } catch (IOException | RuntimeException failure) {
            close();
            throw failure;
        }
    }

    /** Release both paths even on a failed run. */

    @Override
    public void close() throws IOException {
        try {
            tcp.close();
        } finally {
            udp.close();
        }
    }

    /** Enter as an unranked guest, using the standard challenge and card exchange. */

    void login(int index) throws IOException {
        String name = "Bot" + index;
        HelloPacket hello = new HelloPacket("rac3-online-1", name, CapabilityConstants.CLIENT_KEYS | CapabilityConstants.CLIENT_CHAT | CapabilityConstants.CLIENT_KEEPS_ALIVE
                | CapabilityConstants.CLIENT_EXTENDED | CapabilityConstants.CLIENT_SLOTS, 1, "local-load", DiscRegion.PAL, width);
        hello.writeString("none");
        hello.writeInt(extensions);
        send(hello);
        id = until(Packets.HELLO).readInt();
        until(Packets.UDP);
        send(new AccountPacket(Opcodes.Account.BEGIN));
        require(until(Packets.ACCOUNT).readUnsignedByte() == Opcodes.Account.CHALLENGE.ordinal(), "No challenge");
        AccountPacket guest = new AccountPacket(Opcodes.Account.GUEST, name);
        guest.writeString(PlayerKeys.hash("test/" + name));
        send(guest);
        require(until(Packets.ACCOUNT).readUnsignedByte() == Opcodes.Account.LOGGED_IN.ordinal(), "Login failed");
        InputBuffer offer = until(Packets.SECURE_UDP);
        require(offer.readUnsignedByte() == NetworkConstants.SECURE_DATAGRAM_VERSION && offer.readInt() == extensions && offer.readInt() == id
                && offer.readInt() == tcp.getPort() && offer.size() == 68, "Unexpected offer");
        link = offer.readInt();
        byte[] keys = offer.readRemainingBytes();
        sending = new SecretKeySpec(keys, 0, 32, "ChaCha20");
        receiving = new SecretKeySpec(keys, 32, 32, "ChaCha20");
        OutgoingPacket card = new OutgoingPacket(Packets.CARD.ordinal());
        card.writeUnsignedByte(2);
        card.writeString("");
        card.writeUnsignedByte(4);
        card.writeString("1");
        card.writeString("local");
        card.writeUnsignedByte(0);
        card.writeString("none");
        card.writeUnsignedByte(1);
        send(card);
        until(Packets.ROSTER);
    }

    /** First client creates a room. The others use its actual join code. */

    String join(String code) throws IOException {
        boolean host = code.isEmpty();
        PartyPacket request = new PartyPacket(host ? Opcodes.Party.CREATE : Opcodes.Party.JOIN, host ? "Local load" : code);
        request.writeString(FAMILY);
        request.writeUnsignedByte(1);
        if (host) request.writeUnsignedByte(width);

        send(request);
        InputBuffer info = until(Packets.PARTY);
        require(info.readUnsignedByte() == Opcodes.Party.INFO.ordinal(), "Join failed");
        return info.readStrictString(6);
    }

    /** Publish valid settings before starting the movement generation. */

    void start(int count) throws IOException {
        // A server drops the form it does not know.
        for (int length : WIDE_SETTINGS) {
            // The game's own rooms of eight have no second half.
            if (width > 8) sendWideSettings(count, length);

            sendSettings(count, length);
        }

        PartyPacket state = new PartyPacket(Opcodes.Party.STATE);
        state.writeUnsignedByte(MatchState.STARTED.ordinal());
        send(state);
    }

    /**
     * The slots past eight. The object's length tells the forms apart and serves as the revision.
     * @param count The occupied slots.
     * @param length The layout size the server expects.
     */

    private void sendWideSettings(int count, int length) throws IOException {
        ByteBuffer wide = ByteBuffer.allocate(1 + length + Integer.BYTES).put((byte) 4).putInt(1).putInt(1 + length, length).order(ByteOrder.LITTLE_ENDIAN);
        for (int slot = 8; slot < 24; slot++) wide.putShort(453 + 2 * (slot - 8), (short) (slot < count ? slot : -1));

        send(new RelayPacket(NetworkConstants.BROADCAST, wide.array()));
    }

    /**
     * The game's own settings with the first eight slots.
     * @param count The occupied slots.
     * @param revision The matching wide settings revision.
     */

    private void sendSettings(int count, int revision) throws IOException {
        ByteBuffer base = ByteBuffer.allocate(441).put((byte) 2).putInt(1).putInt(1).putInt(-1).putInt(0).putInt(437, revision);
        base.order(ByteOrder.LITTLE_ENDIAN).putShort(397, (short) 41);
        for (int slot = 0; slot < 8; slot++) base.putShort(241 + 2 * slot, (short) (slot < count ? slot : -1));

        send(new RelayPacket(NetworkConstants.BROADCAST, base.array()));
    }

    /** The last voice revision before STATE_GENERATION is the playing roster. */

    void ready() throws IOException {
        generation = until(Packets.STATE_GENERATION).readInt();
        require(generation != 0 && revision != 0, "No active game");

        // Quiet matches can outlast the login timeout.
        if (stream != null) tcp.setSoTimeout(0);
    }

    /**
     * Send one length-prefixed frame on the authenticated game connection.
     * @param packet The frame to send.
     */

    synchronized void send(OutgoingPacket packet) throws IOException {
        output.writeInt(packet.size());
        packet.writeTo(output);
        output.flush();
    }

    /**
     * Reject oversized or truncated frames before decoding their fields.
     * @return The next complete frame.
     */

    InputBuffer next() throws IOException {
        int size = input.readInt();
        require(size > 0 && size <= NetworkConstants.MAX_FRAME_LENGTH - Integer.BYTES, "Bad length");
        byte[] data = input.readNBytes(size);
        require(data.length == size, "Short frame");

        return new InputBuffer(data);
    }

    /** Skip everything before the expected packet. */

    InputBuffer until(Packets expected) throws IOException {
        for (int n = 0; n < 1024; n++) {
            InputBuffer message = next();
            int packet = message.readUnsignedByte();
            if (packet == expected.ordinal()) return message;
            if (packet == Packets.ERROR.ordinal()) throw new IOException("Server refused " + expected + " with " + Opcodes.Error.get(message.readUnsignedByte()));
            if (packet == Packets.VOICE_ROSTER.ordinal()) revision = message.readInt();
        }
        throw new IOException("Missing " + expected);
    }

    /** The echo validates the downlink independently of the bind. */

    void subscribe() throws Exception {
        datagram(Datagram.BIND, new byte[]{1});
        datagram(Datagram.STATE, ByteBuffer.allocate(8).putInt(++probe).putInt(echo).array());
    }

    /** Sequences survive path changes. The server stamps the sender id. */

    void move(boolean tcpOnly) throws Exception {
        byte[] state = ByteBuffer.allocate(48).putInt(generation).putInt(++frame).putInt(target)
                .put((byte) 10).put((byte) 0x80).put((byte) 2).put((byte) 9).array();
        if (tcpOnly) {
            OutgoingPacket packet = new OutgoingPacket(Packets.RELAY_STATE.ordinal());
            packet.writeBytes(state);
            send(packet);
        } else datagram(Datagram.STATE, state);
    }

    /** @return The actual IPv4 packet size including UDP headers. */

    int speak() throws Exception {
        return datagram(Datagram.VOICE, ByteBuffer.allocate(8 + tone.length).putInt(revision).putInt(++audio).put(tone).array());
    }

    /** Voice is opaque to the relay. Accepted audio sizes run from one through 350. */

    void voiceLimits() throws Exception {
        for (int size : new int[]{0, 351, 1, 350})
            datagram(Datagram.VOICE, ByteBuffer.allocate(8 + size).putInt(revision).putInt(++audio).array());
    }

    /**
     * Encrypt a single negotiated datagram with its authenticated wire header.
     * @param kind The negotiated datagram kind.
     * @param body Its payload.
     * @return The bytes sent including UDP and IPv4 headers.
     */

    int datagram(Datagram kind, byte[] body) throws Exception {
        long serial = ++sequence[kind.ordinal()];
        ByteBuffer wire = ByteBuffer.allocate(NetworkConstants.SECURE_DATAGRAM_OVERHEAD + body.length).putInt(NetworkConstants.SECURE_DATAGRAM_MAGIC)
                .put((byte) NetworkConstants.SECURE_DATAGRAM_VERSION).put((byte) kind.ordinal()).putInt(id).putInt(link).putLong(serial);
        wire.put(cipher(Cipher.ENCRYPT_MODE, sending, kind, serial, wire).doFinal(body)).flip();
        require(udp.write(wire) == wire.capacity(), "UDP send failed");
        return wire.capacity() + 28;
    }

    /** Match the existing game datagram codec for the client direction. */

    private static Cipher cipher(int mode, SecretKeySpec key, Datagram kind, long serial, ByteBuffer wire) throws Exception {
        Cipher codec = Cipher.getInstance("ChaCha20-Poly1305");
        codec.init(mode, key, new IvParameterSpec(ByteBuffer.allocate(12).putInt(kind.ordinal()).putLong(serial).array()));
        codec.updateAAD(wire.array(), 0, NetworkConstants.SECURE_DATAGRAM_HEADER);
        return codec;
    }

    /** Time the same provider and framing on a fresh local key, outside the relay sample. */

    static void measureCodec() throws Exception {
        SecretKeySpec key = new SecretKeySpec(javax.crypto.KeyGenerator.getInstance("ChaCha20").generateKey().getEncoded(), "ChaCha20");
        byte[] plain = new byte[180];
        ByteBuffer wire = ByteBuffer.allocate(NetworkConstants.SECURE_DATAGRAM_OVERHEAD + plain.length);
        long encrypt = 0;
        long decrypt = 0;
        int warmup = 5000;
        int count = 10000;
        for (int serial = 1; serial <= count + warmup; serial++) {
            wire.clear().putInt(NetworkConstants.SECURE_DATAGRAM_MAGIC).put((byte) NetworkConstants.SECURE_DATAGRAM_VERSION).put((byte) Datagram.VOICE.ordinal())
                    .putInt(1).putInt(1).putLong(serial);
            long start = System.nanoTime();
            cipher(Cipher.ENCRYPT_MODE, key, Datagram.VOICE, serial, wire).doFinal(plain, 0, plain.length, wire.array(), NetworkConstants.SECURE_DATAGRAM_HEADER);
            long middle = System.nanoTime();
            byte[] copy = cipher(Cipher.DECRYPT_MODE, key, Datagram.VOICE, serial, wire)
                    .doFinal(wire.array(), NetworkConstants.SECURE_DATAGRAM_HEADER, wire.remaining());
            long end = System.nanoTime();
            require(Arrays.equals(copy, plain), "Voice codec mismatch");
            if (serial > warmup) {
                encrypt += middle - start;
                decrypt += end - middle;
            }
        }
        System.out.printf(java.util.Locale.ROOT, "180-byte payload: encrypt %.3f us, decrypt %.3f us%n", encrypt / 1000.0 / count, decrypt / 1000.0 / count);
    }

    /** Authenticate every downlink before including it in delivery statistics. */

    boolean read(RelayLoad.Sample sample) throws Exception {
        buffer.clear();
        int size = udp.read(buffer);
        if (size == 0) return false;

        buffer.flip();
        require(size >= NetworkConstants.SECURE_DATAGRAM_OVERHEAD && size <= NetworkConstants.MAX_DATAGRAM_LENGTH
                && buffer.getInt() == NetworkConstants.SECURE_DATAGRAM_MAGIC && buffer.get() == NetworkConstants.SECURE_DATAGRAM_VERSION, "Unexpected UDP framing");
        Datagram kind = Datagram.get(buffer.get());
        require(kind != null && buffer.getInt() == id && buffer.getInt() == link, "Unexpected link");
        long serial = buffer.getLong();
        byte[] body = cipher(Cipher.DECRYPT_MODE, receiving, kind, serial, buffer).doFinal(buffer.array(), NetworkConstants.SECURE_DATAGRAM_HEADER, buffer.remaining());
        ByteBuffer message = ByteBuffer.wrap(body);
        switch (kind) {
            case VOICE -> {
                require(body.length == tone.length + 12 && sources.contains(message.getInt()) && message.getInt() == revision
                        && Arrays.equals(body, 12, body.length, tone, 0, tone.length), "Voice delivery mismatch");
                // A warmup frame can still be waiting in the kernel.
                if (message.getInt(8) <= sample.skip) return true;

                sample.voices++;
                sample.down += size + 28;
            }
            case STATE -> {
                if (body.length == 8) echo = message.getInt(4);
                // Recorded movement has its own checks.
                else if (stream != null) stream.receive(body, size + 28);
                else {
                    require(body.length == 48 && message.getInt() == generation && message.getInt(8) == origin, "Wrong movement generation");
                    if (message.getInt(4) > sample.skip) sample.arrival(id);
                }
            }
            case BIND -> require(body.length == 8, "Bad bind acknowledgement");
            case STATUS -> throw new IOException("Voice refused");
        }
        return true;
    }

    /** @return The generation of the movement it sends. */

    int getGeneration() {
        return generation;
    }

    /** Reject invalid observations even without JVM assertions. */

    static void require(boolean condition, String reason) throws IOException {
        if (!condition) throw new IOException(reason);
    }
}
