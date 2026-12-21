package com.openrac.server.net.packets.game.in;

import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.server.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.party.Party;
import com.openrac.server.party.PartyController;
import com.openrac.utils.Clock;

/**
 * Opcodes 5 and 6 are optional reports. Only opcode 2 can answer an outstanding challenge.
 */

public class IncomingIntegrityPacket extends IncomingPacket {
    /**
     * Responses share the clock request budget.
     */

    public IncomingIntegrityPacket() {
        super(true, Connection::getTimeLimit);
    }

    /**
     * Checks the answer's shape and passes it to the party controller.
     * @param connection The authenticated game link.
     * @param payload Operation and its bounded body.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        Session sender = connection.getSession();
        if (!sender.isOn(connection.getChannel())) return;

        int op = payload.size() == 0 ? -1 : payload.readUnsignedByte();
        if (op == Opcodes.Integrity.CLAIM.ordinal() || op == Opcodes.Integrity.ACTIVITY.ordinal()) {
            Party party = sender.getParty();
            if (party != null) party.observe(sender, op, payload);
            return;
        }
        // Only a fixed-size answer of operation 2 can be genuine.
        if (payload.size() != 40 || op != Opcodes.Integrity.ANSWER.ordinal()) {
            connection.strike("INTEGRITY");
            return;
        }

        PartyController.answer(connection.getSession(), payload.readInt(), payload.readInt(), payload.readRemainingBytes(), Clock.now());
    }
}
