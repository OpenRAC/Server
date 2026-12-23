package com.openrac.api.net.netty.handlers;

import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.http.HttpMessage;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpRequest;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.HttpCall;
import com.openrac.api.net.http.Router;
import com.openrac.api.net.netty.HttpMessages;
import com.openrac.api.system.constants.HttpConstants;

import java.util.concurrent.Executor;

/**
 * Collects one bounded body. A larger one is refused in the same JSON as any other error.
 */

public final class HttpBodyHandler extends HttpObjectAggregator {
    private final Router router;
    private final Executor workers;

    /**
     * @param router Audits the refusals.
     * @param workers Runs the router outside the event loop.
     */

    public HttpBodyHandler(Router router, Executor workers) {
        super(HttpConstants.MAX_BODY_BYTES);
        this.router = router;
        this.workers = workers;
    }

    /**
     * @param context The connection of an oversized request.
     * @param message The request's head.
     */

    @Override
    protected void handleOversizedMessage(ChannelHandlerContext context, HttpMessage message) {
        HttpCall call = HttpMessages.toCall(context.channel(), (HttpRequest) message, "");
        ApiException problem = new ApiException(400, "BODY_TOO_LARGE", "Request exceeds " + HttpConstants.MAX_BODY_BYTES + " bytes.");
        workers.execute(() -> HttpMessages.send(context, router.reject(call, problem)));
    }
}
