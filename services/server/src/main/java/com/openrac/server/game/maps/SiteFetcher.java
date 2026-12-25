package com.openrac.server.game.maps;

import com.openrac.server.system.constants.MapConstants;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Downloads the map list and the maps, without cookies or credentials. GitHub redirects a release's
 * file to its file servers.
 */

public class SiteFetcher implements AutoCloseable {
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(MapConstants.SITE_CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL).build();

    /**
     * Drops the open connections.
     */

    @Override
    public void close() {
        client.shutdownNow();
    }

    /**
     * Downloads a file whole.
     * @param address Where it is.
     * @param limit The most bytes it may have.
     * @return Its bytes.
     * @throws IOException If it did not come, or not within the limits.
     * @throws InterruptedException When the server is stopping.
     */

    public byte[] fetch(URI address, int limit) throws IOException, InterruptedException {
        CompletableFuture<HttpResponse<byte[]>> answer = client.sendAsync(HttpRequest.newBuilder(address).build(),
                HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), limit));

        try {
            // A request's own timeout would not count the body.
            HttpResponse<byte[]> response = answer.get(MapConstants.SITE_TIMEOUT.toSeconds(), TimeUnit.SECONDS);

            // Only a whole file will do.
            if (response.statusCode() != HttpURLConnection.HTTP_OK) throw new IOException("HTTP " + response.statusCode());

            return response.body();
        } catch (ExecutionException failure) {
            throw new IOException(failure.getCause().getClass().getSimpleName(), failure.getCause());
        } catch (TimeoutException slow) {
            throw new IOException("too slow", slow);
        } finally {
            // Does nothing once it is done.
            answer.cancel(true);
        }
    }
}
