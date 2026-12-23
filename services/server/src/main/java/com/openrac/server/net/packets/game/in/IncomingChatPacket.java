package com.openrac.server.net.packets.game.in;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.values.ChatChannel;
import com.openrac.common.net.packets.values.ChatFormat;
import com.openrac.server.controllers.ChatController;
import com.openrac.server.game.chat.ChatMessage;
import com.openrac.server.game.chat.ChatText;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.system.constants.ChatConstants;

/**
 * Reads a chat line, in the older encoding that only carries party text or in the one with a
 * channel, a format and a number. Both draw from the same bucket, and neither is ever logged.
 */

public class IncomingChatPacket extends IncomingPacket {
    private final boolean extended;

    /**
     * Creates the packet, limited like chat.
     * @param extended Whether it carries a channel, format and message id.
     */

    public IncomingChatPacket(boolean extended) {
        super(true, Connection::getChatLimit);
        this.extended = extended;
    }

    /**
     * Checks the line and hands it to the chat.
     * @param connection The sending connection.
     * @param payload The complete packet body.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        Session session = connection.getSession();
        ChatChannel channel = extended ? ChatChannel.get(payload.readUnsignedByte()) : ChatChannel.PARTY;
        ChatMessage message = null;

        // An unknown audience says nothing about the rest.
        if (channel != null) message = extended ? readExtended(payload) : readLegacy(payload);

        // The newer encoding is for players who showed their card.
        if (message == null || extended && session.getCard() == null) {
            connection.reject("sent an invalid chat message");
            return;
        }

        ChatController.send(session, channel, message);
    }

    /**
     * Reads a line in the older encoding, which has no header and always goes to the party.
     * @param payload The packet's payload.
     * @return The line, or null when it is invalid.
     */

    static ChatMessage readLegacy(InputBuffer payload) {
        String text = payload.readStrictString(ChatConstants.MAX_CHAT_LENGTH);

        return payload.size() != 0 || !ChatText.isDisplayable(text) ? null : new ChatMessage(0, text);
    }

    /**
     * Reads a line in the newer encoding.
     * @param payload The rest of the packet after the channel.
     * @return The line, or null when it is invalid.
     */

    static ChatMessage readExtended(InputBuffer payload) {
        ChatFormat format = ChatFormat.get(payload.readUnsignedByte());
        int id = payload.readInt();

        // Zero is how older clients' lines are told apart.
        if (format == null || id == 0) return null;

        return format == ChatFormat.QUICK ? readQuick(payload, id) : readText(payload, id);
    }

    /**
     * Reads a phrase, which is one preset number and never free text.
     * @param payload The rest of the packet.
     * @param id The sender's number for the line.
     * @return The line, or null when no client has that phrase.
     */

    private static ChatMessage readQuick(InputBuffer payload, int id) {
        // Nothing may follow the number.
        if (payload.size() != 1) return null;

        int phrase = payload.readUnsignedByte();

        return phrase > ChatConstants.MAX_QUICK_MESSAGE ? null : new ChatMessage(id, phrase);
    }

    /**
     * Reads the typed text that fills the rest of a packet.
     * @param payload The rest of the packet.
     * @param id The sender's number for the line.
     * @return The line, or null when there is nothing to show.
     */

    static ChatMessage readText(InputBuffer payload, int id) {
        String text = payload.readUtf8(payload.size(), ChatConstants.MAX_CHAT_LENGTH);

        return ChatText.isDisplayable(text) ? new ChatMessage(id, text) : null;
    }
}
