package com.openrac.server.game.rac3;

import com.openrac.server.game.rac3.layout.MessageLayout;
import com.openrac.server.game.room.GameMessage;

/** Reads the sends of Up Your Arsenal. */

public final class Rac3Message {
    private Rac3Message() {}

    /**
     * Parses a send and checks it against the console's fixed layouts.
     * @param data The raw send, kind byte first.
     * @param width The number of client slots in the party.
     * @return The message, or null when it is malformed.
     */

    public static GameMessage decode(byte[] data, int width) {
        GameMessage message = GameMessage.open(data, width);

        // Only messages that match a known layout are relayed.
        return message != null && MessageLayout.isValid(message, width) ? message : null;
    }
}
