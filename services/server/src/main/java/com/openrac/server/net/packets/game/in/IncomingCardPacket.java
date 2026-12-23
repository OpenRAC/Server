package com.openrac.server.net.packets.game.in;

import com.openrac.common.controllers.ModStateController;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.server.controllers.RosterController;
import com.openrac.server.game.chat.PlayerCard;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;

/**
 * Reads what a player says about its device and client, once its connection has negotiated chat.
 */

public class IncomingCardPacket extends IncomingPacket {
    private static final String NO_MODS = "none";

    /**
     * Creates the packet, with a rate of its own for device changes.
     */

    public IncomingCardPacket() {
        super(true, Connection::getCardLimit);
    }

    /**
     * Checks the card and publishes it.
     * @param connection The sending connection.
     * @param payload The complete packet body.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        PlayerCard card = PlayerCard.read(payload);

        // Cards only make sense once chat is negotiated and the body parses.
        if (!connection.getSession().canChat() || card == null) {
            connection.reject("sent an invalid card");
            return;
        }

        // Hidden cards follow the same rule as public cards.
        if (!card.mods().equals(NO_MODS)) {
            ModStateController.refuseMods(connection.getChannel());
            return;
        }

        RosterController.setCard(connection.getSession(), card);
    }
}
