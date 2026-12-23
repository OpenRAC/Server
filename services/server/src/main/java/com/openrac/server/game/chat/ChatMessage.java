package com.openrac.server.game.chat;

import com.openrac.common.net.packets.values.ChatFormat;

import java.nio.charset.StandardCharsets;

/**
 * One chat line, already checked.
 * @param format Whether the player typed it or picked a phrase.
 * @param id The sender's number for it, 0 from clients that number none.
 * @param body The UTF-8 bytes, or the phrase's one byte.
 * @param text The text for older clients, null for a phrase.
 */

public record ChatMessage(ChatFormat format, int id, byte[] body, String text) {
    /**
     * Creates a line of typed text.
     * @param id The sender's number for it.
     * @param text The text.
     */

    public ChatMessage(int id, String text) {
        this(ChatFormat.TEXT, id, text.getBytes(StandardCharsets.UTF_8), text);
    }

    /**
     * Creates a line of one phrase every client has.
     * @param id The sender's number for it.
     * @param phrase The phrase's number.
     */

    public ChatMessage(int id, int phrase) {
        this(ChatFormat.QUICK, id, new byte[]{(byte) phrase}, null);
    }
}
