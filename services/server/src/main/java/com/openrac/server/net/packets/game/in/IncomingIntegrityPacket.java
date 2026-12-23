package com.openrac.server.net.packets.game.in;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.utils.Clock;
import com.openrac.server.controllers.IntegrityController;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.system.constants.IntegrityConstants;

/**
 * Reads the answer to a data check, or a member's optional report on another. Only an answer can
 * settle an open challenge.
 */

public class IncomingIntegrityPacket extends IncomingPacket {
    /**
     * Creates the packet; answers share the clock request budget.
     */

    public IncomingIntegrityPacket() {
        super(true, Connection::getTimeLimit);
    }

    /**
     * Checks the packet's shape and passes it on.
     * @param connection The authenticated game link.
     * @param payload Operation and its bounded body.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        Session session = connection.getSession();

        // A superseded connection has no say in the vote.
        if (!session.isOn(connection.getChannel())) return;

        Opcodes.Integrity opcode = payload.size() == 0 ? null : Opcodes.Integrity.get(payload.readUnsignedByte());

        switch (opcode) {
            case CLAIM, ACTIVITY -> IntegrityController.observe(session, opcode.ordinal(), payload);
            case ANSWER -> handleAnswer(connection, payload);
            case null, default -> connection.strike("INTEGRITY");
        }
    }

    /**
     * Reads an answer to a challenge.
     * @param connection The connection that sent it.
     * @param payload The rest of the packet.
     */

    private void handleAnswer(Connection connection, InputBuffer payload) {
        // Only a fixed-size answer can be genuine.
        if (payload.size() != IntegrityConstants.ANSWER_LENGTH) {
            connection.strike("INTEGRITY");
            return;
        }

        IntegrityController.answer(connection.getSession(), payload.readInt(), payload.readInt(), payload.readRemainingBytes(), Clock.now());
    }
}
