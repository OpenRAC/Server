package com.openrac.api.utils;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;

import java.nio.BufferUnderflowException;
import java.util.List;

/**
 * One chat message as the game server echoes it to a room.
 * @param sender The sender's session.
 * @param channel City, game or team, from zero.
 * @param text The message.
 */

public record ChatText(int sender, int channel, String text) {
    private static final List<String> presets = List.of("Good game", "Help!", "Attacking the base", "Defend the base", "Thanks", "Sorry",
            "Follow me", "On my way");

    /**
     * @param body Single complete legacy or extended server echo, including packet type.
     * @param limit Maximum encoded message length.
     * @return The validated display fields, or null for another or incomplete message.
     */

    public static ChatText read(InputBuffer body, int limit) {
        try {
            int packet = body.readUnsignedByte();
            ChatText line = null;
            if (packet == Packets.CHAT.ordinal()) line = new ChatText(body.readInt(), Channel.GAME.ordinal(), body.readStrictString(limit));
            else if (packet == Packets.CHAT2.ordinal()) line = readExtended(body, limit);

            // Trailing bytes mean this is some other message.
            boolean complete = line != null && body.size() == 0 && line.channel < Channel.values().length && !line.text.isEmpty();
            return complete ? line : null;
        } catch (BufferUnderflowException incomplete) {
            return null;
        }
    }

    /**
     * @param body A message that names its channel, after the packet type.
     * @param limit Maximum encoded message length.
     * @return The message, or null when its format is unknown.
     */

    private static ChatText readExtended(InputBuffer body, int limit) {
        int sender = body.readInt();
        int channel = body.readUnsignedByte();
        int format = body.readUnsignedByte();
        body.readInt();
        if (format == Format.TEXT.ordinal()) return new ChatText(sender, channel, body.readUtf8(body.size(), limit));

        int index = body.readUnsignedByte();
        // A newer client may know more messages than this list.
        return format == Format.PRESET.ordinal() && index < presets.size() ? new ChatText(sender, channel, presets.get(index)) : null;
    }

    /**
     * Who reads a message. Older clients only ever wrote to their game.
     */

    private enum Channel { CITY, GAME, TEAM }

    /**
     * How a message is written: as text, or as a number from the list of presets.
     */

    private enum Format { TEXT, PRESET }
}
