package com.openrac.net.packets.out;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;
import io.netty.channel.Channel;

import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.charset.StandardCharsets;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/** Bounded zlib messages split across ordinary length-prefixed frames. */

public final class AdminPacket extends OutgoingPacket {
    private static final int CHUNK = 60_000;
    private static final Gson json = new GsonBuilder().setStrictness(Strictness.STRICT).create();

    /**
     * @param op Control message.
     * @param fields Ordered handshake strings.
     */

    public AdminPacket(Admin.Op op, String... fields) {
        super(Packets.ADMIN.ordinal(), op.ordinal());
        for (String field : fields) writeString(field);
    }

    /**
     * @param payload Body after the packet id.
     * @return A known administration opcode.
     */

    public static Admin.Op opcode(InputBuffer payload) {
        int index = payload.readUnsignedByte();
        // Future versions need an explicit handshake.
        if (index >= Admin.Op.values().length) throw new BufferUnderflowException();

        return Admin.Op.values()[index];
    }

    /**
     * @param link Established TLS channel.
     * @param op Message type.
     * @param body A shared wire record.
     */

    public static void send(Channel link, Admin.Op op, Object body) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DeflaterOutputStream stream = new DeflaterOutputStream(bytes)) {
            stream.write(json.toJson(body).getBytes(StandardCharsets.UTF_8));
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
        byte[] data = bytes.toByteArray();
        // Prevent fragments from two writes interleaving on the same link.
        link.eventLoop().execute(() -> {
            for (int offset = 0; offset < data.length; offset += CHUNK) {
                AdminPacket packet = new AdminPacket(op);
                packet.writeInt(data.length - offset);
                packet.write(data, offset, Math.min(CHUNK, data.length - offset));
                link.write(packet);
            }
            link.flush();
        });
    }

    /** One bounded accumulator per channel, used only by its event loop. */

    public static final class Reader {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private int remaining;
        private Class<?> type;

        /**
         * @param payload One fragment.
         * @param model Expected record.
         * @param limit Maximum inflated bytes.
         * @param <T> Message type.
         * @return The complete message or null until its final fragment.
         */

        public <T> T read(InputBuffer payload, Class<T> model, int limit) {
            int count = payload.readInt();
            // Reject gaps, type changes and unbounded allocations before buffering.
            if (count <= 0 || count > limit || payload.size() != Math.min(CHUNK, count)
                    || remaining != 0 && (type != model || count != remaining)) throw new BufferUnderflowException();

            type = model;
            remaining = count - payload.size();
            bytes.writeBytes(payload.readRemainingBytes());
            if (remaining > 0) return null;

            try (InflaterInputStream in = new InflaterInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
                byte[] decoded = in.readNBytes(limit + 1);
                // A small compressed frame must not expand without bound.
                if (decoded.length > limit) throw new BufferUnderflowException();

                T value = json.fromJson(new String(decoded, StandardCharsets.UTF_8), model);
                if (value == null) throw new BufferUnderflowException();

                return value;
            } catch (IOException | RuntimeException invalid) {
                throw new BufferUnderflowException();
            } finally {
                bytes.reset();
            }
        }
    }
}
