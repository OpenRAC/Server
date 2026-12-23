package com.openrac.server.net.api;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;

import com.openrac.api.model.LiveFeed.Line;
import com.openrac.api.utils.ChatText;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.ChatConstants;
import com.openrac.server.system.constants.FeedConstants;

import java.util.function.Consumer;
import java.util.function.Supplier;

/** Counts one player's bytes below framing and above TLS, and passes on the chat it sends. */

final class ChannelTap extends ChannelDuplexHandler {

    private final Session session;
    private final ByteCounter counter;
    private final Supplier<Consumer<Line>> reader;

    /**
     * Creates the tap of one connection.
     * @param session The player behind the connection.
     * @param counter Adds up the bytes of every connection.
     * @param reader Who reads chat now, or null when nobody does.
     */

    ChannelTap(Session session, ByteCounter counter, Supplier<Consumer<Line>> reader) {
        this.session = session;
        this.counter = counter;
        this.reader = reader;
    }

    /**
     * Counts a received buffer and forwards it untouched.
     * @param context The connection's context.
     * @param message The buffer.
     */

    @Override
    public void channelRead(ChannelHandlerContext context, Object message) {
        // Only buffers have a size.
        if (message instanceof ByteBuf bytes) counter.addIncoming(bytes.readableBytes());

        context.fireChannelRead(message);
    }

    /**
     * Counts a sent buffer. A slow or failing chat reader cannot hold up the game's write.
     * @param context The connection's context.
     * @param message The buffer.
     * @param promise Completes with the write.
     */

    @Override
    public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) {
        try {
            // Only buffers have a size.
            if (message instanceof ByteBuf bytes) {
                counter.addOutgoing(bytes.readableBytes());
                readEcho(bytes);
            }
        } finally {
            context.write(message, promise);
        }
    }

    /**
     * Passes on the player's own chat. The server's echo proves that it accepted the message, and
     * only the sender's copy counts.
     * @param bytes A framed outbound buffer.
     */

    private void readEcho(ByteBuf bytes) {
        Consumer<Line> chat = reader.get();

        // Length prefixes and unrelated messages cannot be chat.
        if (chat == null || !isOwnChat(bytes)) return;

        ChatText line = ChatText.read(new InputBuffer(bytes.nioBuffer(bytes.readerIndex(), bytes.readableBytes())), ChatConstants.MAX_CHAT_LENGTH);

        // Malformed text is not shown.
        if (line == null) return;

        Party party = session.getParty();

        chat.accept(new Line(session.getName(), party == null ? "" : party.getCode(), line.channel(), line.text()));
    }

    /**
     * Tells a chat message of this player from every other packet.
     * @param bytes A framed outbound buffer.
     * @return Whether the size, the type and the sender match.
     */

    private boolean isOwnChat(ByteBuf bytes) {
        int size = bytes.readableBytes();

        // The size alone rules out most packets.
        if (size < FeedConstants.MIN_CHAT_ECHO_BYTES || size > FeedConstants.MAX_CHAT_ECHO_BYTES) return false;

        int offset = bytes.readerIndex();
        int packet = bytes.getUnsignedByte(offset);

        return (packet == Packets.CHAT2.ordinal() || packet == Packets.CHAT.ordinal()) && bytes.getInt(offset + 1) == session.getId();
    }
}
