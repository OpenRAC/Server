package com.openrac.api.net.netty.handlers;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.DefaultHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaderValues;
import io.netty.handler.codec.http.HttpResponse;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpUtil;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.handler.timeout.ReadTimeoutHandler;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.ApiResponse;
import com.openrac.api.net.http.HttpCall;
import com.openrac.api.net.http.Router;
import com.openrac.api.net.hub.HubClient;
import com.openrac.api.net.netty.EventStream;
import com.openrac.api.net.netty.HttpMessages;

import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executor;
import java.util.concurrent.Semaphore;

/**
 * Answers one request per connection. Only the event stream keeps the channel open afterwards.
 */

public final class HttpRequestHandler extends SimpleChannelInboundHandler<FullHttpRequest> {
    private static final String INVALID_BODY = "!"; // Never decodes, so the router audits the refusal.

    private final Router router;
    private final EventStream stream;
    private final Executor workers;
    private final Semaphore capacity;
    private boolean received;

    /**
     * @param router Answers the requests.
     * @param stream Feeds the event streams.
     * @param workers Runs the router outside the event loop.
     * @param capacity How many requests may run at once.
     */

    public HttpRequestHandler(Router router, EventStream stream, Executor workers, Semaphore capacity) {
        this.router = router;
        this.stream = stream;
        this.workers = workers;
        this.capacity = capacity;
    }

    /**
     * @param context The connection.
     * @param request A complete, bounded request.
     */

    @Override
    protected void channelRead0(ChannelHandlerContext context, FullHttpRequest request) {
        // A second request could race the first one's answer.
        if (received) {
            context.close();
            return;
        }
        received = true;

        HttpCall call = HttpMessages.toCall(context.channel(), request, readBody(request));
        // Refuse early rather than queue behind slow work.
        if (!capacity.tryAcquire()) {
            HttpMessages.send(context, ApiResponse.failure(ApiException.limited("Service busy.")));
            return;
        }
        workers.execute(() -> {
            try {
                answer(context, call);
            } finally {
                capacity.release();
            }
        });
    }

    /**
     * Never logs request contents or decoder diagnostics.
     * @param context The failed connection.
     * @param cause The transport failure.
     */

    @Override
    public void exceptionCaught(ChannelHandlerContext context, Throwable cause) {
        context.close();
    }

    /**
     * @param request A complete request.
     * @return Its body as text, or one the router refuses.
     */

    private static String readBody(FullHttpRequest request) {
        CharSequence type = HttpUtil.getMimeType(request);
        boolean json = type != null && HttpHeaderValues.APPLICATION_JSON.contentEqualsIgnoreCase(type);
        // Only declared JSON is ever parsed.
        if (!request.decoderResult().isSuccess() || request.content().isReadable() && !json) return INVALID_BODY;

        try {
            return StandardCharsets.UTF_8.newDecoder().decode(request.content().nioBuffer()).toString();
        } catch (CharacterCodingException malformed) {
            return INVALID_BODY;
        }
    }

    /**
     * Runs the router off the event loop.
     * @param context The connection.
     * @param call The request.
     */

    private void answer(ChannelHandlerContext context, HttpCall call) {
        ApiResponse response = ScopedValue.where(HubClient.source, call.ip()).call(() -> router.handle(call));
        // A granted subscription keeps the connection.
        if (response.stream() != null) context.executor().execute(() -> openStream(context, call.authorization(), response.stream().chat()));
        else HttpMessages.send(context, response);
    }

    /**
     * Keeps the authorized channel open until its session expires or it disconnects.
     * @param context The subscriber's connection.
     * @param authorization The bearer, checked again on every heartbeat.
     * @param chat Whether it also receives live chat.
     */

    private void openStream(ChannelHandlerContext context, String authorization, boolean chat) {
        // The reader may have left while the router worked.
        if (!context.channel().isActive()) return;

        context.pipeline().remove(ReadTimeoutHandler.class);
        HttpResponse response = new DefaultHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.OK);
        HttpMessages.protect(response.headers());
        response.headers().set(HttpHeaderNames.CONTENT_TYPE, "text/event-stream").set("X-Accel-Buffering", "no");
        HttpUtil.setTransferEncodingChunked(response, true);
        context.writeAndFlush(response);
        stream.subscribe(context.channel(), authorization, chat);
    }
}
