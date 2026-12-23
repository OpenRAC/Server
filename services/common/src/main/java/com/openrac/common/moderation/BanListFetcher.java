package com.openrac.common.moderation;

import com.openrac.common.database.banlists.SubscriptionRow;
import com.openrac.common.system.constants.SubscriptionConstants;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;

/**
 * Downloads ban lists outside any database transaction, without redirects, cookies or credentials.
 */

public final class BanListFetcher implements AutoCloseable {
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(SubscriptionConstants.CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER).build();

    /**
     * Drops the open connections once nothing downloads any more.
     */

    @Override
    public void close() {
        client.shutdownNow();
    }

    /**
     * @param source The subscription as the download begins.
     * @return What the publisher answered, or a failure. None of it goes to the log.
     * @throws InterruptedException When the service is stopping.
     */

    public Response fetch(SubscriptionRow source) throws InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(source.url())).timeout(SubscriptionConstants.REQUEST_TIMEOUT);

        // Only an accepted copy may be asked for again by its etag.
        if (source.etag() != null) request.header("If-None-Match", source.etag());

        try {
            HttpResponse<byte[]> response = client.send(request.build(),
                    HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), SubscriptionConstants.MAX_DOCUMENT_BYTES));
            String etag = response.headers().firstValue("ETag").orElse(null);
            String body = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(response.body())).toString();

            return new Response(response.statusCode(), etag, body);
        } catch (CharacterCodingException invalid) {
            return new Response(HttpURLConnection.HTTP_OK, null, "");
        } catch (IOException unavailable) {
            return new Response(SubscriptionConstants.UNREACHABLE, null, "");
        }
    }

    /**
     * What a publisher answered.
     * @param status The HTTP status, or zero when it could not be reached.
     * @param etag What it calls this copy, or null.
     * @param body The document, empty when the copy here is still current.
     */

    public record Response(int status, String etag, String body) {
        private static final String ETAG_PATTERN = "(W/)?\"[!#-~]{0,256}\"";

        /**
         * Checks the answer against the subscription.
         * @param source The subscription, with its last good copy.
         * @param now The time, in milliseconds since 1970.
         * @return The verified revision. A refusal throws its public code.
         */

        public BanList verify(SubscriptionRow source, long now) {
            // Nobody answered, or not with a list.
            if (status == SubscriptionConstants.UNREACHABLE) throw new IllegalArgumentException("UNREACHABLE");
            if (status != HttpURLConnection.HTTP_OK && !isCached()) throw new IllegalArgumentException("HTTP_" + status);

            // "Not modified" only counts for the exact copy that was asked about.
            if (isCached() && (source.etag() == null || source.document() == null || etag != null && !etag.equals(source.etag())))
                throw new IllegalArgumentException("INVALID_304");

            String document = isCached() ? source.document() : body;
            BanList list = BanList.verify(document, source.issuer(), source.publicKey());

            // A list from tomorrow or from last week does not count.
            if (list.getStart() > now) throw new IllegalArgumentException("FUTURE");
            if (list.getExpiry() <= now) throw new IllegalArgumentException("EXPIRED");

            // One serial never names two revisions.
            if (list.serial() < source.serial() || list.serial() == source.serial() && !document.equals(source.document()))
                throw new IllegalArgumentException("ROLLBACK");

            return list;
        }

        /**
         * @return Whether the publisher said that the copy here is still current.
         */

        boolean isCached() {
            return status == HttpURLConnection.HTTP_NOT_MODIFIED;
        }

        /**
         * @return The etag to ask with next time, or null to download the list again.
         */

        String getValidator() {
            return etag != null && etag.matches(ETAG_PATTERN) ? etag : null;
        }
    }
}
