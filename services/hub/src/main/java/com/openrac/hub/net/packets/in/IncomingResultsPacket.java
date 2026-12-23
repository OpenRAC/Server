package com.openrac.hub.net.packets.in;

import com.openrac.common.database.accounts.AccountRow;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.system.constants.ResultConstants;
import com.openrac.hub.controllers.LoginController;
import com.openrac.hub.controllers.RankingController;
import com.openrac.hub.net.Connection;
import com.openrac.hub.net.packets.model.IncomingPacket;

/**
 * Takes a signed result from a registered server, or from a player that carries a copy.
 */

public final class IncomingResultsPacket extends IncomingPacket {
    /**
     * Creates the packet; only an introduced connection may upload.
     */

    public IncomingResultsPacket() {
        super(true);
    }

    /**
     * Checks the envelope's size and its sender, and hands it over.
     * @param connection The uploader's connection.
     * @param payload The signed result packet.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        AccountRow account = LoginController.getAccount(connection.getChannel());
        boolean known = connection.getServer() != null || account != null;

        // The opcode, a signature and at least one byte before it.
        if (!RankingController.isActive() || !known || payload.size() <= ResultConstants.SIGNATURE_BYTES + 1
                || payload.size() > ResultConstants.RESULT_LIMIT + 1 || payload.readUnsignedByte() != Opcodes.Results.SIGNED_RESULT.ordinal()) {
            connection.reject("sent invalid result");
            return;
        }

        RankingController.submit(connection.getChannel(), account == null ? 0 : account.id(), payload.readRemainingBytes());
    }
}
