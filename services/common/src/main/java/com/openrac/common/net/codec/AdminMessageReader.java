package com.openrac.common.net.codec;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.system.constants.AdminConstants;

import java.io.ByteArrayOutputStream;
import java.nio.BufferUnderflowException;

/**
 * Joins the fragments of one ADMIN message. Each link holds its own, used only by its event loop.
 */

public final class AdminMessageReader {
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

    private int remaining; // Compressed bytes still to come.
    private Class<?> expected; // The record the open message holds.

    /**
     * Takes the next fragment.
     * @param payload One fragment, after its opcode.
     * @param model The record this opcode carries.
     * @param limit The most bytes the message may hold, compressed or not.
     * @param <T> The record's type.
     * @return The complete message, or null until its last fragment.
     */

    public <T> T read(InputBuffer payload, Class<T> model, int limit) {
        int count = payload.readInt();

        // Refuse gaps, type changes and unbounded messages before buffering.
        if (count <= 0 || count > limit || payload.size() != Math.min(AdminConstants.CHUNK_BYTES, count) || !follows(model, count))
            throw new BufferUnderflowException();

        expected = model;
        remaining = count - payload.size();
        bytes.writeBytes(payload.readRemainingBytes());

        // More fragments of this message are on their way.
        if (remaining > 0) return null;

        try {
            return AdminMessageCodec.decode(bytes.toByteArray(), model, limit);
        } finally {
            bytes.reset();
        }
    }

    /**
     * @param model The record the fragment claims to hold.
     * @param count The compressed bytes left, this fragment included.
     * @return Whether the fragment opens a message or continues the open one.
     */

    private boolean follows(Class<?> model, int count) {
        return remaining == 0 || expected == model && count == remaining;
    }
}
