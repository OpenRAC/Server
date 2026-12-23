package com.openrac.server.net;

import com.openrac.net.packets.Opcodes;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

/** Decode the untrusted media header before session or key lookup. */
public final class VoiceFuzz {
    /** A voice body needs metadata, audio and space for the relay stamp. */
    public static void fuzzerTestOneInput(byte[] bytes) {
        ByteBuf input = Unpooled.wrappedBuffer(bytes);
        try {
            SecureDatagram.Header header = SecureDatagram.Header.read(input);
            if (header == null) return;
            if (header.sequence() <= 0 || input.readerIndex() != 0) throw new AssertionError();
            if (header.kind() == Opcodes.Datagram.VOICE && (bytes.length <= SecureDatagram.OVERHEAD + 8 || bytes.length > 396))
                throw new AssertionError();
        } finally {
            input.release();
        }
    }
}
