package com.openrac.server.net.packets.game.in;

import com.openrac.net.packets.model.InputBuffer;
import com.openrac.server.Constants;
import com.openrac.server.Session;
import com.openrac.server.chat.ChatRouter;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;

import java.nio.charset.StandardCharsets;

/**
 * Both chat encodings share the same connection bucket. Never log the body.
 */

public class IncomingChatPacket extends IncomingPacket {
    private final boolean extended;

    /**
     * @param extended Whether this packet carries a channel, format and message id.
     */

    public IncomingChatPacket(boolean extended) {
        super(true, Connection::getChatLimit);
        this.extended = extended;
    }

    /**
     * @param connection The sending connection.
     * @param payload The complete packet body.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        Session session = connection.getSession();
        int channel = extended ? payload.readUnsignedByte() : ChatRouter.PARTY;
        int format = extended ? payload.readUnsignedByte() : 0;
        int id = extended ? payload.readInt() : 0;

        if (extended && (session.card() == null || channel > ChatRouter.TEAM || format > 1 || id == 0)) {
            connection.reject("sent an invalid chat header");
            return;
        }

        if (format == 1) {
            if (payload.size() != 1 || Byte.toUnsignedInt(payload.buffer().get(payload.buffer().position())) > 7) {
                connection.reject("sent an invalid quick message");
                return;
            }
            ChatRouter.send(session, channel, format, id, payload.readRemainingBytes(), null);
            return;
        }

        String message = extended ? payload.readUtf8(payload.size(), Constants.MAX_CHAT_LENGTH) : payload.readStrictString(Constants.MAX_CHAT_LENGTH);
        if (payload.size() != 0 || !displayable(message)) {
            connection.reject("sent an invalid chat message");
            return;
        }

        ChatRouter.send(session, channel, format, id, message.getBytes(StandardCharsets.UTF_8), message);
    }

    /**
     * A name made entirely of spaces, fillers or detached marks could make the roster unusable.
     * @param text Decoded name or chat body.
     * @return Whether there is a visible base character and no control code.
     */

    static boolean displayable(String text) {
        return text.codePoints().noneMatch(IncomingChatPacket::control) && text.codePoints().anyMatch(IncomingChatPacket::base);
    }

    private static boolean base(int c) {
        if (Character.isSpaceChar(c) || c == 0x115f || c == 0x1160 || c == 0x2800 || c == 0x3164 || c == 0xffa0) return false;

        return switch (Character.getType(c)) {
            case Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK, Character.UNASSIGNED -> false;
            default -> true;
        };
    }

    private static boolean control(int c) {
        return Character.isISOControl(c) || Character.getType(c) == Character.FORMAT || c == 0x2028 || c == 0x2029;
    }
}
