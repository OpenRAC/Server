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
import io.netty.handler.codec.http.HttpMessage;
import io.netty.handler.codec.http.HttpRequest;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.util.NetUtil;

import com.openrac.system.Environment;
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
    private final boolean web;
    private boolean received;

    HttpHandler(Router router, Executor workers, Semaphore capacity, boolean web) {
        this.web = web;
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
        String ip = address(Admin.address(context.channel().remoteAddress()), request.headers().getAll("X-Forwarded-For"));
        List<String> bearer = request.headers().getAll(HttpHeaderNames.AUTHORIZATION);
        String auth = bearer.size() == 1 ? bearer.getFirst() : "";
        List<String> origins = request.headers().getAll(HttpHeaderNames.ORIGIN);
        String origin = origins.size() == 1 ? origins.getFirst() : "";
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
        Panel panel = web ? new Panel(request.headers()) : null;
        if (!capacity.tryAcquire()) {
            reply(context, new Router.Response(429, Router.json.toJson(new Problem(429, "RATE_LIMITED", "Service busy.").body())));
            return;
        }
        workers.execute(() -> {
            try {
                if (web) browser(context, panel, method, uri, ip, header, content);
                else if (method.equals("GET") && uri.equals("/metrics") && content.isEmpty() && router.live.pulse.enabled())
                    reply(context, 200, new Panel.Asset("text/plain; version=0.0.4; charset=utf-8", router.live.metrics().getBytes(StandardCharsets.UTF_8), null));
                else api(context, null, method, uri, ip, auth, header, content, origin);
            } finally {
                capacity.release();
            }
        });
    }

    /** Only the browser prefix can turn a cookie into a bearer. */

    private void browser(ChannelHandlerContext context, Panel panel, String method, String uri, String ip, boolean header, String body) {
        if (method.equals("GET") && body.isEmpty()) {
            Panel.Asset asset = Panel.asset(uri);
            if (asset != null) {
                reply(context, 200, asset);
                return;
            }
            if (uri.equals("/admin/csrf") && panel.allows(method)) {
                reply(context, 200, panel.challenge());
                return;
            }
        }
        if (!uri.startsWith(Panel.PREFIX) || uri.startsWith(Panel.PREFIX + "web/")) {
            reply(context, router.reject(method, ip, Problem.missing()));
            return;
        }
        if (!panel.allows(method)) {
            reply(context, router.reject(method, ip, new Problem(403, "CSRF", "Reload the page and try again.")));
            return;
        }
        api(context, panel, method, "/v1/" + uri.substring(Panel.PREFIX.length()), ip, panel.bearer(), header, body, "");
    }

    /** Both paths pass through the same input, role, audit and rate checks. */

    private void api(ChannelHandlerContext context, Panel panel, String method, String uri, String ip, String auth, boolean header, String content, String origin) {
        Router.Response response = ScopedValue.where(AdminClient.source, ip)
                .call(() -> router.handle(method, uri, ip, auth, header, content, panel == null || panel.interactive, origin));
        String path = uri.split("[?]", 2)[0];
        if (response.status() == 200 && path.equals("/v1/events/stream")) {
            boolean chat = Router.json.fromJson(response.body(), com.google.gson.JsonObject.class).get("chat").getAsBoolean();
            context.executor().execute(() -> stream(context, auth, chat));
        } else if (panel == null) reply(context, response);
        else reply(context, response.status(), panel.response(path, response));
    }

    /**
     * @param context Channel with a transport failure.
     * @param cause Never log request contents or decoder diagnostics.
     */

    @Override
    public void exceptionCaught(ChannelHandlerContext context, Throwable cause) {
        context.close();
    }

    /** Ignore forwarded addresses unless an explicitly trusted peer supplies exactly one. */

    static String address(String peer, List<String> forwarded) {
        if (forwarded.size() != 1 || peer.isEmpty()) return peer;

        String value = forwarded.getFirst();
        if (value.contains("%") || value.contains("[")) return peer;
        if (!NetUtil.isValidIpV4Address(value) && !NetUtil.isValidIpV6Address(value)) return peer;

        for (String trusted : Environment.getString("API_TRUSTED_PROXIES", "").split(","))
            if (peer.equals(trusted.strip())) return Moderation.address(value);

        return peer;
    }

    /**
     * Keep the authorized channel open until expiry or disconnect.
     * @param context Subscriber connection.
     * @param auth Bearer header for deadline checks.
     */

    private void stream(ChannelHandlerContext context, String auth, boolean chat) {
        if (!context.channel().isActive()) return;

        context.pipeline().remove(ReadTimeoutHandler.class);
        HttpResponse response = new DefaultHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.OK);
        response.headers().set(HttpHeaderNames.CONTENT_TYPE, "text/event-stream").set(HttpHeaderNames.CACHE_CONTROL, "no-store")
                .set("X-Accel-Buffering", "no");
        Panel.protect(response.headers());
        HttpUtil.setTransferEncodingChunked(response, true);
        context.writeAndFlush(response);
        router.live.subscribe(context.channel(), auth, chat);
    }

    /**
     * Complete one HTTP exchange and release the connection.
     * @param context Client connection.
     * @param result Encoded status and body.
     */

    private static void reply(ChannelHandlerContext context, Router.Response result) {
        reply(context, result.status(), Panel.json(result.body(), null));
    }

    /** Static files and JSON share transport protections. */

    private static void reply(ChannelHandlerContext context, int status, Panel.Asset asset) {
        HttpResponse response = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.valueOf(status), Unpooled.wrappedBuffer(asset.bytes()));
        Panel.protect(response.headers());
        response.headers().set(HttpHeaderNames.CONTENT_TYPE, asset.type()).set(HttpHeaderNames.CONNECTION, "close");
        if (asset.cookie() != null) response.headers().set(HttpHeaderNames.SET_COOKIE, asset.cookie());

        HttpUtil.setContentLength(response, asset.bytes().length);
        context.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE);
    }

    /** Keep framing failures in the same JSON error format as validation errors. */

    static final class Bodies extends HttpObjectAggregator {
        private final Router router;
        private final Executor workers;

        Bodies(Router router, Executor workers) {
            super(16_384);
            this.router = router;
            this.workers = workers;
        }

        /**
         * @param context Channel receiving an oversized request.
         * @param message Original request headers.
         */

        @Override
        protected void handleOversizedMessage(ChannelHandlerContext context, HttpMessage message) {
            String method = ((HttpRequest) message).method().name();
            String ip = address(Admin.address(context.channel().remoteAddress()), message.headers().getAll("X-Forwarded-For"));
            workers.execute(() -> reply(context, router.reject(method, ip, new Problem(400, "BODY_TOO_LARGE", "Request exceeds 16384 bytes."))));
        }
    }
}
