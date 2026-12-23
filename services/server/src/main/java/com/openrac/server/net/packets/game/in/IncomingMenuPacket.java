package com.openrac.server.net.packets.game.in;

import com.openrac.common.net.limits.RateLimit;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.server.controllers.PartyController;
import com.openrac.server.controllers.RoleController;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.net.packets.model.PacketFields;

import java.util.function.Function;

/**
 * A request from the game's own admin and report menus. Every one is checked and carried out under
 * the membership lock, so nobody leaves in between.
 */

abstract class IncomingMenuPacket extends IncomingPacket {
    /**
     * Creates a request that is limited per connection.
     * @param limit Picks the connection's bucket for it.
     */

    protected IncomingMenuPacket(Function<Connection, RateLimit> limit) {
        super(true, limit);
    }

    /**
     * Checks that the client speaks the menus' protocol, then runs the request.
     * @param connection The connection that sent it.
     * @param payload The packet's payload.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        Session actor = connection.getSession();

        // A resumed session has moved on to another connection.
        if (!actor.isOn(connection.getChannel())) return;

        PacketFields.require(actor.hasAdminProtocol() && actor.canChat() && AdmissionRules.isSecure(actor));

        synchronized (PartyController.class) {
            receive(connection, actor, payload);
        }
    }

    /**
     * Runs the request.
     * @param connection The connection that sent it.
     * @param actor The player.
     * @param payload The packet's payload.
     */

    protected abstract void receive(Connection connection, Session actor, InputBuffer payload);

    /**
     * @param actor The player.
     * @return Whether it is in a room with others to act on.
     */

    protected static boolean isPresent(Session actor) {
        return AdmissionRules.isAdmitted(actor) && !actor.isAway() && !RoleController.getMembers(actor).isEmpty();
    }
}
