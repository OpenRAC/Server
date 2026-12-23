package com.openrac.common.net.tls;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.ByteToMessageDecoder;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslHandler;
import io.netty.util.concurrent.ScheduledFuture;

import com.openrac.common.system.constants.TlsConstants;
import com.openrac.common.utils.logger.Log;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Peeks at the first record without consuming it. The same deadline covers silence, a partial
 * prefix and the handshake. All callbacks run on the channel's event loop.
 */

final class TlsDetector extends ByteToMessageDecoder {
    private static final String REQUIRED = "TLS 1.3 required. Update your OpenRAC client.\r\n";
    private static final String UPGRADE = "HTTP/1.1 426 Upgrade Required\r\nUpgrade: TLS/1.3\r\nConnection: close\r\n\r\n";

    private final SslContext context;
    private final Semaphore slots;
    private final boolean allowPlain;
    private final boolean http;

    private ScheduledFuture<?> deadline; // Null once the handshake's slot is returned.
    private Runnable refusal; // Null unless the listener turned this address away.
    private boolean refused;

    /**
     * @param context The listener's shared TLS context.
     * @param slots The process's remaining handshake capacity.
     * @param allowPlain Whether this release still accepts old clients.
     * @param http Whether the caller speaks HTTP.
     */

    TlsDetector(SslContext context, Semaphore slots, boolean allowPlain, boolean http) {
        this.context = context;
        this.slots = slots;
        this.allowPlain = allowPlain;
        this.http = http;
    }

    /**
     * @param ctx The newly accepted connection.
     */

    @Override
    public void channelActive(ChannelHandlerContext ctx) {
        // Reserve before allocating an engine or buffering a single byte.
        if (!slots.tryAcquire()) {
            ctx.close();
            return;
        }

        deadline = ctx.executor().schedule(() -> {
            Log.warning(ctx.channel().id().asShortText() + " exceeded the TLS handshake deadline.");
            ctx.close();
        }, TlsConstants.HANDSHAKE_SECONDS, TimeUnit.SECONDS);
        ctx.channel().closeFuture().addListener(done -> release());

        ctx.fireChannelActive();
    }

    /**
     * @param ctx The connection awaiting a protocol.
     * @param input The untouched start of the stream.
     * @param output Unused. Removing the detector passes its buffer downstream.
     */

    @Override
    protected void decode(ChannelHandlerContext ctx, ByteBuf input, List<Object> output) {
        // A fragmented prefix cannot decide the protocol yet.
        if (refused || input.readableBytes() < 2) return;

        int offset = input.readerIndex();
        boolean secure = input.getUnsignedByte(offset) == TlsConstants.HANDSHAKE_RECORD
                && input.getUnsignedByte(offset + 1) == TlsConstants.RECORD_MAJOR_VERSION;

        // A failed TLS handshake can never enter the legacy decoder.
        if (secure) startHandshake(ctx);
        // Legacy traffic bypasses TLS only by explicit listener policy.
        else if (allowPlain) acceptPlain(ctx);
        else refusePlain(ctx);
    }

    /**
     * Hands the connection to a TLS engine.
     * @param ctx The connection, whose ClientHello is still buffered.
     */

    private void startHandshake(ChannelHandlerContext ctx) {
        long started = System.nanoTime();
        SslHandler tls = context.newHandler(ctx.alloc());

        tls.setHandshakeTimeout(TlsConstants.HANDSHAKE_SECONDS, TimeUnit.SECONDS);
        tls.handshakeFuture().addListener(result -> {
            release();

            // The packet handlers log errors for failed handshakes.
            if (!result.isSuccess()) {
                ctx.close();
                return;
            }

            // The refusal waited for a transport the client can read.
            if (refusal != null) refusal.run();

            // TLS 1.3 completes one round trip after ClientHello.
            ctx.channel().attr(ServerTls.handshakeMillis).set((int) TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            Log.info(ctx.channel().id().asShortText() + " negotiated " + tls.engine().getSession().getProtocol() + ".");
        });

        // Replacement forwards the entire buffered ClientHello to SslHandler.
        ctx.pipeline().replace(this, "tls", tls);
    }

    /**
     * Leaves the connection to the legacy decoder.
     * @param ctx The connection, whose first bytes are still buffered.
     */

    private void acceptPlain(ChannelHandlerContext ctx) {
        release();

        // Nothing more of a turned away client is read.
        if (refusal != null) {
            refused = true;
            refusal.run();
            return;
        }

        ctx.pipeline().remove(this);
    }

    /**
     * Tells an old client why it cannot connect, and closes.
     * @param ctx The connection.
     */

    private void refusePlain(ChannelHandlerContext ctx) {
        refused = true;

        // Bypass framing because no application protocol has started.
        String message = http ? UPGRADE + REQUIRED : REQUIRED;

        ctx.writeAndFlush(Unpooled.copiedBuffer(message, StandardCharsets.US_ASCII)).addListener(ChannelFutureListener.CLOSE);
    }

    /**
     * Returns capacity once, even when a handshake failure also closes the connection.
     */

    private void release() {
        // Close and handshake completion can both reach this point.
        if (deadline == null) return;

        deadline.cancel(false);
        deadline = null;
        slots.release();
    }

    /**
     * @param refusal What to send once the transport is known.
     */

    void setRefusal(Runnable refusal) {
        this.refusal = refusal;
    }
}
