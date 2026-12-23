package com.openrac.server.net.packets.game.in;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.server.controllers.ChatController;
import com.openrac.server.game.chat.ChatMessage;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;

/**
 * Reads a line for one player. Whispers draw from the same bucket as public chat.
 */

public class IncomingWhisperPacket extends IncomingPacket {
    /**
     * Creates the packet, limited like chat.
     */

    public IncomingWhisperPacket() {
        super(true, Connection::getChatLimit);
    }

    /**
     * Checks the line and hands it to the chat.
     * @param connection The sending connection.
     * @param payload The peer's session id, the line's number and its text.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        Session session = connection.getSession();
        int target = payload.readInt();
        ChatMessage message = IncomingChatPacket.readText(payload, payload.readInt());

        // Only clients with named rooms can show a whisper.
        if (target <= 0 || message == null || message.id() == 0 || !session.getClient().hasRooms()) {
            connection.reject("sent an invalid whisper");
            return;
        }

        ChatController.whisper(session, target, message);
    }
}
