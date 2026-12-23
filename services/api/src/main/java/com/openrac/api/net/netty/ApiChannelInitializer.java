package com.openrac.api.net.netty;

import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.timeout.ReadTimeoutHandler;

import com.openrac.api.net.http.Router;
import com.openrac.api.net.netty.handlers.HttpBodyHandler;
import com.openrac.api.net.netty.handlers.HttpRequestHandler;
import com.openrac.api.system.constants.HttpConstants;

import java.util.concurrent.Executor;
import java.util.concurrent.Semaphore;

/**
 * Builds the bounded HTTP/1.1 pipeline of each connection, after TLS.
 */

public final class ApiChannelInitializer extends ChannelInitializer<Channel> {
    private final Semaphore capacity = new Semaphore(HttpConstants.MAX_CONCURRENT_REQUESTS);
    private final Router router;
    private final EventStream stream;
    private final Executor workers;

    /**
     * @param router Answers the requests.
     * @param stream Feeds the event streams.
     * @param workers Runs the router outside the event loop.
     */

    public ApiChannelInitializer(Router router, EventStream stream, Executor workers) {
        this.router = router;
        this.stream = stream;
        this.workers = workers;
    }

    /**
     * @param channel A new connection.
     */

    @Override
    protected void initChannel(Channel channel) {
        channel.pipeline().addLast(new ReadTimeoutHandler(HttpConstants.READ_TIMEOUT_SECONDS), new HttpServerCodec(),
                new HttpBodyHandler(router, workers), new HttpRequestHandler(router, stream, workers, capacity));
    }
}
