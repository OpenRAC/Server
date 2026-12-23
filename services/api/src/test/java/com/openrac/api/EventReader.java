package com.openrac.api;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * An open page that follows the API's event stream.
 */

final class EventReader implements AutoCloseable {
    private static final int MAX_LINES = 256;
    private static final String PREFIX = "event: ";
    private final Socket socket;
    private final BufferedReader reader;

    /**
     * @param socket A connection to the API.
     * @param token The staff session.
     * @throws IOException If the connection breaks.
     */

    EventReader(Socket socket, String token) throws IOException {
        this.socket = socket;
        String request = "GET /v1/events/stream?chat=true HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer " + token + "\r\n\r\n";
        socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
        reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
    }

    /**
     * Closes the page.
     * @throws IOException If the connection breaks.
     */

    @Override
    public void close() throws IOException {
        socket.close();
    }

    /**
     * Reads past other events, and the chunks HTTP puts around them.
     * @param name The event to wait for.
     * @return Its data.
     * @throws IOException If the connection breaks.
     */

    String await(String name) throws IOException {
        for (int i = 0; i < MAX_LINES; i++) {
            String line = reader.readLine();
            if (line == null) break;
            if (line.equals(PREFIX + name)) return reader.readLine();
        }

        throw new AssertionError("Missing stream event " + name);
    }
}
