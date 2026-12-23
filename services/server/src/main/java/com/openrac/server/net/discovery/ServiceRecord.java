package com.openrac.server.net.discovery;

import com.openrac.server.system.constants.DiscoveryConstants;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * This server on one network, in DNS-SD: what a query must ask for, and the four records that
 * answer it. The host and instance names are unique per address and port.
 */

final class ServiceRecord {
    private final byte[] address;
    private final int port;
    private final String host;
    private final String instance;

    /**
     * @param address The server's IPv4 address on the network.
     * @param port The game port.
     */

    ServiceRecord(byte[] address, int port) {
        this.address = address;
        this.port = port;

        String label = "openrac-" + HexFormat.of().formatHex(address) + "-" + port;

        host = label + ".local";
        instance = label + "." + DiscoveryConstants.LAN_SERVICE;
    }

    /**
     * Reads a query: a single uncompressed question, exactly as the launcher sends it.
     * @param wire The datagram, read to its end when it is one.
     * @return Whether it asks for this service, and where the answer goes.
     */

    Question readQuestion(ByteBuffer wire) {
        try {
            // The query's number does not matter.
            wire.getShort();

            // Flags, one question, and no records of its own.
            if (wire.getShort() != 0 || wire.getShort() != 1 || wire.getInt() != 0 || wire.getShort() != 0) return Question.NONE;

            String name = readName(wire);
            int type = Short.toUnsignedInt(wire.getShort());
            int group = Short.toUnsignedInt(wire.getShort());

            // The top bit asks for a direct answer.
            if (name == null || (group & 0x7FFF) != 1 || wire.hasRemaining() || !isAbout(name, type)) return Question.NONE;

            return group >>> 15 == 1 ? Question.UNICAST : Question.MULTICAST;
        } catch (BufferUnderflowException exception) {
            // Anybody on the network may send a truncated one.
            return Question.NONE;
        }
    }

    /**
     * Writes the answer: where the service is, on which host and port, and that host's address.
     * @param id The query's number, 0 for a multicast answer.
     * @param ttl How many seconds it holds, 0 to withdraw it.
     * @param question The question to repeat, or null.
     * @return The datagram.
     */

    byte[] createAnswer(int id, int ttl, ByteBuffer question) {
        ByteBuffer wire = ByteBuffer.allocate(DiscoveryConstants.MAX_ANSWER_BYTES);
        ByteBuffer data = ByteBuffer.allocate(DiscoveryConstants.MAX_RECORD_BYTES);

        // An authoritative response with four answers.
        wire.putShort((short) id).putShort((short) 0x8400).putShort((short) (question == null ? 0 : 1)).putShort((short) 4).putInt(0);

        // A direct answer repeats the question.
        if (question != null) wire.put(question);

        writeName(data, instance);
        writeRecord(wire, DiscoveryConstants.LAN_SERVICE, RecordType.POINTER, ttl, data);

        // Priority and weight are zero: there is only one.
        data.clear().putInt(0).putShort((short) port);
        writeName(data, host);
        writeRecord(wire, instance, RecordType.SERVICE, ttl, data);

        writeRecord(wire, instance, RecordType.TEXT, ttl, data.clear().put((byte) 0));
        writeRecord(wire, host, RecordType.ADDRESS, ttl, data.clear().put(address));

        return Arrays.copyOf(wire.array(), wire.position());
    }

    /**
     * Reads a name, one label at a time.
     * @param wire The datagram.
     * @return The name, or null when a label or the whole is too long.
     */

    private static String readName(ByteBuffer wire) {
        StringBuilder name = new StringBuilder();

        for (int length = Byte.toUnsignedInt(wire.get()); length != 0; length = Byte.toUnsignedInt(wire.get())) {
            // Longer lengths mean compression, which no query needs.
            if (length > DiscoveryConstants.MAX_LABEL_LENGTH || name.length() + length > DiscoveryConstants.MAX_NAME_LENGTH) return null;

            // Dots only go between labels.
            if (!name.isEmpty()) name.append('.');

            for (int i = 0; i < length; i++) name.append((char) Byte.toUnsignedInt(wire.get()));
        }

        return name.toString();
    }

    /**
     * Writes a name, one label at a time.
     * @param wire The buffer it goes to.
     * @param name The name.
     */

    private static void writeName(ByteBuffer wire, String name) {
        for (String label : name.split("\\.")) wire.put((byte) label.length()).put(label.getBytes(StandardCharsets.US_ASCII));

        wire.put((byte) 0);
    }

    /**
     * Writes one record.
     * @param wire The answer.
     * @param owner The name it is about.
     * @param type What it holds.
     * @param ttl How many seconds it holds.
     * @param data Its contents.
     */

    private static void writeRecord(ByteBuffer wire, String owner, RecordType type, int ttl, ByteBuffer data) {
        writeName(wire, owner);

        // The top bit replaces cached records; pointers may have several.
        int group = type == RecordType.POINTER || ttl == DiscoveryConstants.LEGACY_TTL_SECONDS ? 1 : 0x8001;

        wire.putShort((short) type.number).putShort((short) group).putInt(ttl).putShort((short) data.position()).put(data.flip());
    }

    /**
     * @param name The name a query asks for.
     * @param type The record type it asks for.
     * @return Whether one of this service's records answers it.
     */

    private boolean isAbout(String name, int type) {
        return RecordType.POINTER.answers(type) && DiscoveryConstants.LAN_SERVICE.equalsIgnoreCase(name)
                || (RecordType.SERVICE.answers(type) || RecordType.TEXT.answers(type)) && instance.equalsIgnoreCase(name)
                || RecordType.ADDRESS.answers(type) && host.equalsIgnoreCase(name);
    }

    /**
     * Tells whether a sender is on the server's own network. Anybody else could have it answer a
     * stranger.
     * @param sender The sender's address.
     * @param bits The network's prefix length.
     * @return Whether it is.
     */

    boolean isLocal(InetAddress sender, int bits) {
        // Only an IPv4 network with a prefix can be compared.
        if (!(sender instanceof Inet4Address) || bits <= 0 || bits > 32 || sender.isMulticastAddress()) return false;

        int difference = ByteBuffer.wrap(address).getInt() ^ ByteBuffer.wrap(sender.getAddress()).getInt();

        return difference >>> (32 - bits) == 0;
    }

    /**
     * What a query wants. NONE means that it asks for something else, or is broken.
     */

    enum Question { NONE, MULTICAST, UNICAST }

    /**
     * The record types of DNS this service takes part in.
     */

    private enum RecordType {
        ADDRESS(1), POINTER(12), TEXT(16), SERVICE(33), ANY(255);

        private final int number;

        /**
         * @param number The type's number in DNS.
         */

        RecordType(int number) {
            this.number = number;
        }

        /**
         * @param asked The type a query asks for.
         * @return Whether this record answers it.
         */

        private boolean answers(int asked) {
            return asked == number || asked == ANY.number;
        }
    }
}
