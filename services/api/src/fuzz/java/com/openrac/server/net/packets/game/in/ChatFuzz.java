package com.openrac.server.net.packets.game.in;

import com.openrac.api.ChatText;
import com.openrac.net.packets.model.InputBuffer;

import java.nio.BufferUnderflowException;

/** Decode every client chat format plus the server echo consumed by the panel. */
public final class ChatFuzz {
    /** Each parser gets an independent read position on the same bytes. */
    public static void fuzzerTestOneInput(byte[] bytes) {
        for (int mode = 0; mode < 3; mode++) {
            InputBuffer input = new InputBuffer(bytes);
            try {
                IncomingChatPacket.Message message = IncomingChatPacket.read(input, mode != 0, mode == 2);
                if (message != null && input.size() != 0) throw new AssertionError();
            } catch (BufferUnderflowException refused) {
                // Short fields and malformed UTF-8 reject the packet.
            }
        }
        ChatText.read(new InputBuffer(bytes), 128);
    }
}
