package com.openrac.server.net.netty.handlers;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandler.Sharable;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.socket.DatagramPacket;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.controllers.DatagramController;

import java.nio.BufferUnderflowException;

/**
 * Handles the server's UDP sockets. It tells plain datagrams from encrypted ones and hands them to
 * the {@link DatagramController}. It keeps nothing, so all sockets share one.
 */

@Sharable
public class DatagramHandler extends SimpleChannelInboundHandler<DatagramPacket> {
    /**
     * Checks a datagram's size and reads it, dropping any that is cut short.
     * @param ctx The channel handler context.
     * @param packet The datagram and its sender.
     */

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, DatagramPacket packet) {
        ByteBuf content = packet.content();

        // No client sends more, and it would not fit common paths.
        if (content.readableBytes() > NetworkConstants.MAX_DATAGRAM_LENGTH) {
            Log.debug("Dropped an oversized datagram.");
            return;
        }

        // Borrow the inbound buffer until routing returns.
        if (content.readableBytes() >= Integer.BYTES && content.getInt(content.readerIndex()) == NetworkConstants.SECURE_DATAGRAM_MAGIC) {
            DatagramController.receiveSecure(ctx.channel(), packet.sender(), content, System.nanoTime());
            return;
        }

        byte[] bytes = new byte[content.readableBytes()];
        content.readBytes(bytes);

        try {
            DatagramController.receive(ctx.channel(), packet.sender(), new InputBuffer(bytes));
        } catch (BufferUnderflowException malformed) {
            Log.debug("Dropped a malformed datagram.");
        }
    }

    /**
     * Logs an error without closing the socket, which many sessions share.
     * @param ctx The channel handler context.
     * @param cause The exception that occurred.
     */

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        Log.error("Error on the UDP socket: " + cause.getClass().getSimpleName());
    }
}
