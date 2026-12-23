package com.openrac.api;

import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.InputBuffer;

import java.nio.BufferUnderflowException;
import java.util.Base64;
import java.util.List;

/** A read-only projection shared by live echoes and supplied report evidence. */

public record ChatText(int sender, int channel, String text) {
    private static final List<String> channels = List.of("City", "Game", "Team");
    private static final List<String> quick = List.of("Good game", "Help!", "Attacking the base", "Defend the base", "Thanks", "Sorry", "Follow me", "On my way");

    /**
     * @param body Single complete legacy or extended server echo, including packet type.
     * @param limit Maximum encoded message length.
     * @return The validated display fields, or null for another or incomplete message.
     */

    public static ChatText read(InputBuffer body, int limit) {
        try {
            int packet = body.readUnsignedByte();
            int sender = body.readInt();
            int channel = 1;
            String text;
            if (packet == Packets.CHAT.ordinal()) text = body.readStrictString(limit);
            else if (packet == Packets.CHAT2.ordinal()) {
                channel = body.readUnsignedByte();
                int format = body.readUnsignedByte();
                body.readInt();
                if (format == 0) text = body.readUtf8(body.size(), limit);
                else {
                    int index = body.readUnsignedByte();
                    if (format != 1 || index >= quick.size()) return null;

                    text = quick.get(index);
                }
            } else return null;

            if (body.size() != 0 || channel >= channels.size() || text.isEmpty()) return null;

            return new ChatText(sender, channel, text);
        } catch (BufferUnderflowException incomplete) {
            return null;
        }
    }

    /** Keep unrecognized records inspectable by digest without guessing their contents. */

    static String describe(String record) {
        if (record.length() > 376) return "Unknown receipt";

        try {
            byte[] frame = Base64.getDecoder().decode(record);
            InputBuffer body = new InputBuffer(frame);
            // Only the evidence view can display a private message.
            if (frame.length > 24 && frame[0] == Packets.WHISPER.ordinal() && frame[1] == 1) {
                body.readUnsignedShort();
                int sender = body.readInt();
                body.readStrictString(128);
                body.readLong();
                body.readInt();
                body.readInt();
                String message = body.readUtf8(body.size(), 128);
                if (!message.isEmpty()) return "Whisper · Session " + sender + " · " + message;
                return "Unknown receipt";
            }
            if (body.size() == 9) {
                Opcodes.Party action = Opcodes.Party.get(body.readUnsignedByte());
                if (action != null) return action.name() + " · Session " + body.readInt() + " · Value " + body.readInt();
            } else {
                ChatText line = read(body, 128);
                if (line != null) return channels.get(line.channel) + " · Session " + line.sender + " · " + line.text;
            }
        } catch (IllegalArgumentException | BufferUnderflowException invalid) {
            return "Unreadable receipt";
        }
        return "Unknown receipt";
    }
}
