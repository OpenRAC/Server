package com.openrac.common.net.codec;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.charset.StandardCharsets;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * The private link's messages: a record as UTF-8 JSON in one zlib stream.
 */

public final class AdminMessageCodec {
    private static final Gson json = new GsonBuilder().setStrictness(Strictness.STRICT).create();

    private AdminMessageCodec() {}

    /**
     * @param message A wire record.
     * @return Its compressed JSON.
     */

    public static byte[] encode(Object message) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        try (DeflaterOutputStream stream = new DeflaterOutputStream(bytes)) {
            stream.write(json.toJson(message).getBytes(StandardCharsets.UTF_8));
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }

        return bytes.toByteArray();
    }

    /**
     * Any fault in the message reads as a malformed packet.
     * @param bytes The compressed JSON.
     * @param model The record it holds.
     * @param limit The most bytes it may inflate to.
     * @param <T> The record's type.
     * @return The message.
     */

    static <T> T decode(byte[] bytes, Class<T> model, int limit) {
        try (InflaterInputStream stream = new InflaterInputStream(new ByteArrayInputStream(bytes))) {
            byte[] decoded = stream.readNBytes(limit + 1);

            // A small compressed frame must not expand without bound.
            if (decoded.length > limit) throw new BufferUnderflowException();

            T message = json.fromJson(new String(decoded, StandardCharsets.UTF_8), model);

            // JSON's null is no message.
            if (message == null) throw new BufferUnderflowException();

            return message;
        } catch (IOException | RuntimeException invalid) {
            throw new BufferUnderflowException();
        }
    }
}
