package com.openrac.common.net.netty.handlers;

import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.net.tls.ServerTls;
import com.openrac.common.utils.logger.Log;

import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;

/**
 * Base inbound handler for the packet protocol. It reads the packet id off each decoded frame and
 * hands the payload to {@link #route(ChannelHandlerContext, Packets, InputBuffer)}. An unknown id, a
 * packet shorter than its fields, or any pipeline error closes the connection.
 */

public abstract class PacketHandler extends SimpleChannelInboundHandler<ByteBuffer> {
    private boolean refused; // The address holds too many connections.

    /**
     * Turns away a client whose address holds too many connections. No HELLO may enter the router
     * while the refusal is being flushed.
     * @param ctx The channel handler context.
     */

    protected final void addressLimit(ChannelHandlerContext ctx) {
        refused = true;
        ServerTls.refuseWhenReady(ctx.channel(), () -> ctx.writeAndFlush(new ErrorPacket(Opcodes.Error.ADDRESS_LIMIT))
                .addListener(ChannelFutureListener.CLOSE));
    }

    /**
     * Resolves the packet id and routes the payload.
     * @param ctx The channel handler context.
     * @param buffer The decoded frame.
     */

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, ByteBuffer buffer) {
        // Nothing more of a turned away client is read.
        if (refused) return;

        // An empty frame has no id to route by.
        Packets packet = buffer.hasRemaining() ? Packets.getFromByte(Byte.toUnsignedInt(buffer.get())) : null;

        // A peer sending ids we never defined is not speaking this protocol.
        if (packet == null) {
            reject(ctx, "sent an unknown packet");
            return;
        }

        try {
            route(ctx, packet, new InputBuffer(buffer));
        } catch (BufferUnderflowException malformed) {
            reject(ctx, "sent a malformed " + packet + " packet");
        }
    }

    /**
     * Closes the connection on any error in the pipeline, an oversized frame included.
     * @param ctx The channel handler context.
     * @param cause The exception that occurred.
     */

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        // A peer dropping the link is routine, not a server error.
        if (cause instanceof IOException) Log.info("Connection " + ctx.channel().id().asShortText() + " lost: " + cause.getClass().getSimpleName() + ".");
        else Log.error("Error on " + ctx.channel().id().asShortText() + ", closing: " + cause.getClass().getSimpleName());

        ctx.close();
    }

    /**
     * Logs why a peer is being dropped and closes its connection.
     * @param ctx The channel handler context.
     * @param reason What the peer did wrong.
     */

    public static void reject(ChannelHandlerContext ctx, String reason) {
        Log.warning(ctx.channel().id().asShortText() + " " + reason + ", closing.");

        ctx.close();
    }

    /**
     * Handles one packet.
     * @param ctx The channel handler context.
     * @param packet The packet id as an enum.
     * @param payload The rest of the packet.
     */

    protected abstract void route(ChannelHandlerContext ctx, Packets packet, InputBuffer payload);
}
