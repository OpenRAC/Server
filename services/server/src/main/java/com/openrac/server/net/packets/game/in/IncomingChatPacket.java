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
    private final boolean whisper;

    /**
     * Creates the packet, limited like chat.
     * @param extended Whether this packet carries a channel, format and message id.
     */

    public IncomingChatPacket(boolean extended) {
        this(extended, false);
    }

    /** Whispers spend the same tokens as public messages. */
    public IncomingChatPacket(boolean extended, boolean whisper) {
        super(true, Connection::getChatLimit);
        this.whisper = whisper;
        this.extended = extended;
    }

    /**
     * Validates the header and body, then hands the message to the chat router.
     * @param connection The sending connection.
     * @param payload The complete packet body.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        Session session = connection.getSession();

        if (whisper) {
            int target = payload.readInt();
            int message = payload.readInt();
            String text = payload.readUtf8(payload.size(), Constants.MAX_CHAT_LENGTH);
            if (!session.social.rooms(session) || target <= 0 || message == 0 || !displayable(text))
                connection.reject("sent an invalid whisper");
            else ChatRouter.whisper(session, target, message, text);
            return;
        }

        // Legacy chat has no header and always goes to the party.
        int channel = extended ? payload.readUnsignedByte() : ChatRouter.PARTY;
        int format = extended ? payload.readUnsignedByte() : 0;
        int id = extended ? payload.readInt() : 0;

        // Extended chat needs a card and a known channel, format and id.
        if (extended && (session.card() == null || channel > ChatRouter.TEAM || format > 1 || id == 0)) {
            connection.reject("sent an invalid chat header");
            return;
        }

        // Quick messages are one preset index, never free text.
        if (format == 1) {
            // The index must be a single byte inside the preset list.
            if (payload.size() != 1 || Byte.toUnsignedInt(payload.buffer().get(payload.buffer().position())) > 7) {
                connection.reject("sent an invalid quick message");
                return;
            }
            ChatRouter.send(session, channel, format, id, payload.readRemainingBytes(), null);
            return;
        }

        // Extended chat is UTF-8 sized by the packet, legacy is a string.
        String message = extended ? payload.readUtf8(payload.size(), Constants.MAX_CHAT_LENGTH) : payload.readStrictString(Constants.MAX_CHAT_LENGTH);

        // Leftover bytes or an invisible text mean a broken client.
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

    /**
     * @param c A code point.
     * @return Whether it is a visible base character, not a space, filler or detached mark.
     */

    private static boolean base(int c) {
        // These code points render as blanks though they are not spaces.
        if (Character.isSpaceChar(c) || c == 0x115f || c == 0x1160 || c == 0x2800 || c == 0x3164 || c == 0xffa0) return false;

        return switch (Character.getType(c)) {
            // Marks and unassigned code points draw nothing on their own.
            case Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK, Character.UNASSIGNED -> false;
            default -> true;
        };
    }

    /**
     * @param c A code point.
     * @return Whether it is a control, format or line separator code.
     */

    private static boolean control(int c) {
        return Character.isISOControl(c) || Character.getType(c) == Character.FORMAT || c == 0x2028 || c == 0x2029;
    }
}
