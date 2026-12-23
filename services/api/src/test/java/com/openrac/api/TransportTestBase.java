package com.openrac.api;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpVersion;
import org.junit.jupiter.api.Assertions;

import com.openrac.api.net.netty.handlers.HttpRequestHandler;
import com.openrac.api.utils.JsonUtils;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.Semaphore;

/**
 * Sends staff requests through the HTTP pipeline as well.
 */

public abstract class TransportTestBase extends StaffTestBase {
    private static final int CAPACITY = 2;

    /**
     * Sends one request through the pipeline's handler, and checks what every answer must carry.
     * @param status The expected status.
     * @param path The whole path.
     * @param body The JSON body, or null for a read.
     * @return The answer's body.
     */

    protected String exchange(int status, String path, Object body) {
        EmbeddedChannel channel = new EmbeddedChannel(new HttpRequestHandler(api.getRouter(), api.getServices().getNetworkServices().getStream(), Runnable::run,
                new Semaphore(CAPACITY)));
        HttpMethod method = body == null ? HttpMethod.GET : HttpMethod.POST;
        DefaultFullHttpRequest request = new DefaultFullHttpRequest(HttpVersion.HTTP_1_1, method, path,
                Unpooled.copiedBuffer(body == null ? "" : JsonUtils.toJson(body), StandardCharsets.UTF_8));
        request.headers().set("Content-Type", "application/json").set("Authorization", authorization).set("X-OpenRAC-Admin", "1");

        channel.writeInbound(request);
        FullHttpResponse response = channel.readOutbound();

        try {
            Assertions.assertEquals(status, response.status().code(), path);
            Assertions.assertTrue(response.headers().get("Content-Security-Policy").contains("frame-ancestors 'none'"));
            Assertions.assertEquals("no-store", response.headers().get("Cache-Control"));
            Assertions.assertNull(response.headers().get("Set-Cookie"));
            return response.content().toString(StandardCharsets.UTF_8);
        } finally {
            response.release();
            channel.finishAndReleaseAll();
        }
    }

    /**
     * @param status The expected status.
     * @param path The path under /v1.
     * @param body The JSON body, or null for a read.
     * @return The parsed answer.
     */

    protected JsonObject exchangeJson(int status, String path, Object body) {
        return JsonParser.parseString(exchange(status, "/v1/" + path, body)).getAsJsonObject();
    }
}
