package com.openrac.common.net.packets.out;

import io.netty.channel.Channel;

import com.openrac.common.net.codec.AdminMessageCodec;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.admin.AdminOpcode;
import com.openrac.common.system.constants.AdminConstants;

/**
 * The private link between the API, the hub and its game servers: the handshake's strings, and
 * compressed messages split across ordinary frames.
 */

public final class AdminPacket extends OutgoingPacket {
    /**
     * An opcode with its strings: the handshake.
     * @param opcode The admin opcode.
     * @param fields The strings that follow it, in order.
     */

    public AdminPacket(AdminOpcode opcode, String... fields) {
        super(Packets.ADMIN.ordinal(), opcode.ordinal());

        for (String field : fields) writeString(field);
    }

    /**
     * One fragment of a compressed message.
     * @param opcode The admin opcode.
     * @param message The whole compressed message.
     * @param offset Where this fragment starts.
     */

    private AdminPacket(AdminOpcode opcode, byte[] message, int offset) {
        this(opcode);

        int remaining = message.length - offset;

        writeInt(remaining);
        write(message, offset, Math.min(AdminConstants.CHUNK_BYTES, remaining));
    }

    /**
     * Compresses a message and writes its fragments together.
     * @param channel The established link.
     * @param opcode The admin opcode.
     * @param message The record to send.
     */

    public static void send(Channel channel, AdminOpcode opcode, Object message) {
        byte[] bytes = AdminMessageCodec.encode(message);

        // Fragments of two messages must not interleave on one link.
        channel.eventLoop().execute(() -> {
            for (int offset = 0; offset < bytes.length; offset += AdminConstants.CHUNK_BYTES) channel.write(new AdminPacket(opcode, bytes, offset));

            channel.flush();
        });
    }
}
