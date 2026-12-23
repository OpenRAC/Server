package com.openrac.net;

import com.openrac.net.netty.PacketChannelInitializer;
import com.openrac.net.packets.Packets;

import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.TooLongFrameException;

import java.nio.ByteBuffer;

/** Run the server's stream decoder without a socket or a session. */
public final class FramingFuzz {
    private static final PacketChannelInitializer pipeline = new PacketChannelInitializer() {
        /** Leave the decoded frames in the embedded channel. */
        @Override
        protected void addLastHandlers(ChannelPipeline channel) {
        }
    };

    /** Exercise fragmentation, concatenation and packet id decoding. */
    public static void fuzzerTestOneInput(byte[] bytes) {
        EmbeddedChannel channel = new EmbeddedChannel();
        try {
            pipeline.initPipeline(channel.pipeline());
            int split = bytes.length / 2;
            channel.writeInbound(Unpooled.wrappedBuffer(bytes, 0, split));
            channel.writeInbound(Unpooled.wrappedBuffer(bytes, split, bytes.length - split));
            ByteBuffer frame;
            while ((frame = channel.readInbound()) != null) {
                if (frame.remaining() > NetworkConstants.MAX_FRAME_LENGTH - 4) throw new AssertionError();
                if (frame.hasRemaining()) Packets.getFromByte(Byte.toUnsignedInt(frame.get()));
            }
        } catch (TooLongFrameException refused) {
            // An oversized prefix closes the real connection.
        } finally {
            channel.finishAndReleaseAll();
        }
    }
}
