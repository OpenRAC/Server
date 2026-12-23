package com.openrac.server.net.packets.game.in;

import com.openrac.net.packets.model.AdmissionPolicy;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.server.Session;
import com.openrac.server.chat.ChatRouter;
import com.openrac.server.chat.PlayerCard;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;

/** Accepts cards only after the game connection has negotiated chat. */

public class IncomingCardPacket extends IncomingPacket {
    /** Uses a separate rate limit for device changes. */

    public IncomingCardPacket() {
        super(true, Connection::getCardLimit);
    }

    /**
     * Reads the card and hands it to the chat router.
     * @param connection The sending connection.
     * @param payload The complete packet body.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        Session session = connection.getSession();
        PlayerCard card = PlayerCard.read(payload);

        // Cards only make sense once chat is negotiated and the body parses.
        if (!session.canChat() || card == null) {
            connection.reject("sent an invalid card");
            return;
        }

        // Hidden cards follow the same rule as public cards.
        if (!card.mods().equals("none")) {
            AdmissionPolicy.refuseMods(connection.getChannel());
            return;
        }

        ChatRouter.card(session, card);
    }
}
