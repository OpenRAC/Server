package com.openrac.hub.moderation.banlist;

import com.openrac.hub.moderation.banlist.SubscriptionStore.Subscription;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/** Downloads bounded snapshots outside SQL transactions. No redirects, cookies or service credentials. */

public final class ListFetcher implements AutoCloseable {
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();

    /** Release pooled connections after stopping the poller. */

    @Override
    public void close() {
        client.shutdownNow();
    }

    /**
     * @param source The pin, URL and validator at the start of the request.
     * @return The candidate document or a safe failure code. No response text goes to logs.
     */

    public Response fetch(Subscription source) throws InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(source.url())).timeout(Duration.ofSeconds(15));
        // Only validators belonging to an accepted document can be reused.
        if (source.etag() != null) request.header("If-None-Match", source.etag());

        try {
            HttpResponse<byte[]> response = client.send(request.build(), HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), BanList.MAX_BYTES));
            String etag = response.headers().firstValue("ETag").orElse(null);
            String body = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(response.body())).toString();
            return new Response(response.statusCode(), etag, body);
        } catch (CharacterCodingException invalid) {
            return new Response(200, null, "");
        } catch (IOException unavailable) {
            return new Response(0, null, "");
        }
    }

    /** Transport result. HTTP 304 is valid only for the exact cached representation we requested. */

    public record Response(int status, String etag, String body) {
        /** @return The next conditional request's validator, or null for an unconditional fetch. */

        String validator() {
            return etag != null && etag.matches("(W/)?\"[!#-~]{0,256}\"") ? etag : null;
        }

        /** @return A verified revision, or throw a public rejection code without changing the cache. */

        BanList verify(Subscription source, long now) {
            if (status == 0) throw new IllegalArgumentException("UNREACHABLE");
            if (status != 200 && status != 304) throw new IllegalArgumentException("HTTP_" + status);

            // A validator alone cannot renew a signed expiry.
            if (status == 304 && (source.etag() == null || source.document() == null || etag != null && !etag.equals(source.etag())))
                throw new IllegalArgumentException("INVALID_304");

            String document = status == 304 ? source.document() : body;
            BanList list = BanList.verify(document, source.issuer(), source.publicKey());
            if (list.issuedAt() * 1000 > now) throw new IllegalArgumentException("FUTURE");
            if (list.expiresAt() * 1000 <= now) throw new IllegalArgumentException("EXPIRED");

            // An identical 200 from an unconditional origin is a cache hit.
            if (list.serial() < source.serial() || list.serial() == source.serial() && !document.equals(source.document()))
                throw new IllegalArgumentException("ROLLBACK");

            return list;
        }
    }
}
