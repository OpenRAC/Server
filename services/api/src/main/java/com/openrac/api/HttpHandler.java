package com.openrac.api;

import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.DefaultHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpResponse;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpUtil;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.handler.timeout.ReadTimeoutHandler;

import com.openrac.net.packets.model.Admin;

import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Semaphore;

/** One request per connection. Only SSE retains the channel after authentication. */

final class HttpHandler extends SimpleChannelInboundHandler<FullHttpRequest> {
    private final Router router;
    private final Executor workers;
    private final Semaphore capacity;
    private boolean received;

    HttpHandler(Router router, Executor workers, Semaphore capacity) {
        this.router = router;
        this.workers = workers;
        this.capacity = capacity;
    }

    /**
     * @param context HTTPS connection.
     * @param request Complete, bounded request.
     */

    @Override
    protected void channelRead0(ChannelHandlerContext context, FullHttpRequest request) {
        if (received) {
            context.close();
            return;
        }
        received = true;
        String method = request.method().name();
        String uri = request.uri();
        String ip = Admin.address(context.channel().remoteAddress());
        List<String> bearer = request.headers().getAll(HttpHeaderNames.AUTHORIZATION);
        String auth = bearer.size() == 1 ? bearer.getFirst() : "";
        boolean header = request.headers().getAll("X-OpenRAC-Admin").equals(List.of("1"));
        String type = HttpUtil.getMimeType(request) == null ? "" : HttpUtil.getMimeType(request).toString();
        String body;
        try {
            if (!request.decoderResult().isSuccess() || request.content().isReadable() && !type.equalsIgnoreCase("application/json"))
                throw new CharacterCodingException();

            body = StandardCharsets.UTF_8.newDecoder().decode(request.content().nioBuffer()).toString();
        } catch (CharacterCodingException malformed) {
            // Invalid UTF-8 follows the same audited rejection path as bad JSON.
            body = "!";
        }
        String content = body;
        if (!capacity.tryAcquire()) {
            reply(context, new Router.Response(429, Router.json.toJson(new Problem(429, "RATE_LIMITED", "Service busy.").body())));
            return;
        }
        workers.execute(() -> {
            try {
                Router.Response response = router.handle(method, uri, ip, auth, header, content);
                if (response.status() == 200 && uri.split("[?]", 2)[0].equals("/v1/events/stream")) context.executor().execute(() -> stream(context, auth));
                else reply(context, response);
            } finally {
                capacity.release();
            }
        });
    }

    /**
     * @param context Channel with a transport failure.
     * @param cause Never log request contents or decoder diagnostics.
     */

    @Override
    public void exceptionCaught(ChannelHandlerContext context, Throwable cause) {
        context.close();
    }

    private void stream(ChannelHandlerContext context, String auth) {
        if (!context.channel().isActive()) return;

        context.pipeline().remove(ReadTimeoutHandler.class);
        HttpResponse response = new DefaultHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.OK);
        response.headers().set(HttpHeaderNames.CONTENT_TYPE, "text/event-stream").set(HttpHeaderNames.CACHE_CONTROL, "no-store")
                .set("X-Accel-Buffering", "no");
        HttpUtil.setTransferEncodingChunked(response, true);
        context.writeAndFlush(response);
        router.live.subscribe(context.channel(), auth);
    }

    private void reply(ChannelHandlerContext context, Router.Response result) {
        byte[] bytes = result.body().getBytes(StandardCharsets.UTF_8);
        HttpResponse response = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.valueOf(result.status()), Unpooled.wrappedBuffer(bytes));
        response.headers().set(HttpHeaderNames.CONTENT_TYPE, "application/json; charset=utf-8").set(HttpHeaderNames.CACHE_CONTROL, "no-store")
                .set(HttpHeaderNames.CONNECTION, "close").set("X-Content-Type-Options", "nosniff");
        HttpUtil.setContentLength(response, bytes.length);
        context.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE);
    }
}
