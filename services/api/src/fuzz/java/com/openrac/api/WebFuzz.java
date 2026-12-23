package com.openrac.api;

import com.openrac.net.packets.model.InputBuffer;

import java.nio.BufferUnderflowException;

/** Exercise the URL, query and strict JSON decoders without dispatching a request. */
public final class WebFuzz {
    /** The first line is the request target and the rest is the body. */
    public static void fuzzerTestOneInput(byte[] bytes) {
        try {
            String request = new InputBuffer(bytes).readUtf8(bytes.length, 65536);
            int end = request.indexOf(10);
            String uri = end < 0 ? request : request.substring(0, end);
            String content = end < 0 ? "" : request.substring(end + 1);
            Input decoded = new Input(content.isEmpty() ? "GET" : "POST", uri, "192.0.2.1", "", true, content);
            if (decoded.parts.length == 0 || decoded.filters.size() > 12) throw new AssertionError();
        } catch (BufferUnderflowException | Problem refused) {
            // Malformed text and bad requests are ordinary input errors.
        }
    }
}
