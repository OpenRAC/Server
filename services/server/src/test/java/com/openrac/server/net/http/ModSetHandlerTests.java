package com.openrac.server.net.http;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpClientCodec;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpVersion;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.server.database.ModSetStore;
import com.openrac.server.game.modset.ModSets;
import com.openrac.server.system.constants.ModSetConstants;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Mod sets over the real HTTP pipeline: the round trip, the statuses, the size limit and the rates.
 */

@DisplayName("Mod Set Handler")
class ModSetHandlerTests {
    private static final long DAY = 86_400_000L;

    private final ModSetStore store = new ModSetStore(10, 30 * DAY, System::currentTimeMillis, () -> "K7M29QXR");
    private final HttpChannelInitializer initializer = new HttpChannelInitializer(store);

    /**
     * A channel with a real remote address, which embedded ones lack.
     */

    private static final class AddressedChannel extends EmbeddedChannel {
        private final InetSocketAddress remote;

        private AddressedChannel(String address) throws IOException {
            super(false, false);

            remote = new InetSocketAddress(InetAddress.getByName(address), 40000);
        }

        /**
         * @return The address given to the constructor.
         */

        @Override
        protected SocketAddress remoteAddress0() {
            return remote;
        }
    }

    /**
     * Sends one request through the real pipeline, from an address of its own.
     * @return The whole response.
     */

    private FullHttpResponse send(String address, HttpMethod method, String uri, byte[] body) throws Exception {
        AddressedChannel server = new AddressedChannel(address);
        EmbeddedChannel client = new EmbeddedChannel(new HttpClientCodec(), new HttpObjectAggregator(1 << 20));

        initializer.initPipeline(server.pipeline());
        server.register();

        ByteBuf content = Unpooled.wrappedBuffer(body);
        FullHttpRequest request = new DefaultFullHttpRequest(HttpVersion.HTTP_1_1, method, uri, content);

        request.headers().set(HttpHeaderNames.HOST, "test");
        request.headers().setInt(HttpHeaderNames.CONTENT_LENGTH, body.length);

        client.writeOutbound(request);

        ByteBuf bytes;

        while ((bytes = client.readOutbound()) != null) server.writeInbound(bytes);

        server.runPendingTasks();

        while ((bytes = server.readOutbound()) != null) client.writeInbound(bytes);

        client.finish();
        server.close();

        return client.readInbound();
    }

    @Test
    @DisplayName("A set goes up and comes back, whatever the code's case or dash")
    public void testRoundTrip() throws Exception {
        byte[] body = ModSets.deflate(ModSets.create());
        FullHttpResponse put = send("10.0.0.1", HttpMethod.PUT, "/v1/modsets", body);

        Assertions.assertEquals(200, put.status().code());
        Assertions.assertEquals("{\"code\":\"K7M29QXR\"}", put.content().toString(StandardCharsets.UTF_8));

        for (String code : List.of("K7M29QXR", "k7m2-9qxr")) {
            FullHttpResponse get = send("10.0.0.1", HttpMethod.GET, "/v1/modsets/" + code, new byte[0]);

            Assertions.assertEquals(200, get.status().code());
            Assertions.assertArrayEquals(body, ByteBufUtil.getBytes(get.content()));
        }
    }

    @Test
    @DisplayName("Requests that make no sense get the right status")
    public void testStatuses() throws Exception {
        Assertions.assertEquals(404, send("10.0.0.2", HttpMethod.GET, "/v1/modsets/AAAAAAAA", new byte[0]).status().code());
        Assertions.assertEquals(404, send("10.0.0.2", HttpMethod.GET, "/", new byte[0]).status().code());
        Assertions.assertEquals(405, send("10.0.0.2", HttpMethod.GET, "/v1/modsets", new byte[0]).status().code());
        Assertions.assertEquals(405, send("10.0.0.2", HttpMethod.DELETE, "/v1/modsets/AAAAAAAA", new byte[0]).status().code());
        Assertions.assertEquals(400, send("10.0.0.2", HttpMethod.PUT, "/v1/modsets", "not a set".getBytes(StandardCharsets.UTF_8)).status().code());
    }

    @Test
    @DisplayName("A body over the size limit is refused before it is read")
    public void testTooLarge() throws Exception {
        byte[] big = new byte[ModSetConstants.MODSET_MAX_BODY_BYTES + 1];

        Assertions.assertEquals(413, send("10.0.0.3", HttpMethod.PUT, "/v1/modsets", big).status().code());
    }

    @Test
    @DisplayName("Each address has its own rate")
    public void testRates() throws Exception {
        byte[] body = ModSets.deflate(ModSets.create());

        for (int i = 0; i < ModSetConstants.MODSET_PUTS_PER_MINUTE; i++)
            Assertions.assertEquals(200, send("10.0.0.4", HttpMethod.PUT, "/v1/modsets", body).status().code());

        Assertions.assertEquals(429, send("10.0.0.4", HttpMethod.PUT, "/v1/modsets", body).status().code());
        Assertions.assertEquals(200, send("10.0.0.5", HttpMethod.PUT, "/v1/modsets", body).status().code());

        for (int i = 0; i < ModSetConstants.MODSET_GETS_PER_MINUTE; i++)
            Assertions.assertEquals(200, send("10.0.0.6", HttpMethod.GET, "/v1/modsets/K7M29QXR", new byte[0]).status().code());

        Assertions.assertEquals(429, send("10.0.0.6", HttpMethod.GET, "/v1/modsets/K7M29QXR", new byte[0]).status().code());
    }
}
