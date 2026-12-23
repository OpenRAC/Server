package com.openrac.hub.net.packets.in;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.utils.auth.LoginProof;
import com.openrac.common.utils.auth.ServerKeys;
import com.openrac.hub.controllers.AccountController;
import com.openrac.hub.controllers.IdentityController;
import com.openrac.hub.net.Connection;
import com.openrac.hub.net.packets.model.IncomingPacket;

/**
 * Logs a client in to its account, or out of it.
 */

public class IncomingAccountPacket extends IncomingPacket {
    /**
     * Creates the packet; only an introduced connection may ask.
     */

    public IncomingAccountPacket() {
        super(true);
    }

    /**
     * Reads the opcode and runs it.
     * @param connection The connection that sent the request.
     * @param payload The account packet's payload.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        // Servers check tokens through VERIFY, never log in.
        if (!connection.isGuest(Packets.ACCOUNT)) return;

        switch (Opcodes.Account.get(payload.readUnsignedByte())) {
            case LOGIN -> AccountController.login(connection.getChannel(), connection.getAddress(), payload.readString(), payload.readString());
            case BEGIN -> LoginProof.begin(connection.getChannel(), ServerKeys.forChannel(connection.getChannel()), LoginProof.Role.HUB);
            case PROOF -> IdentityController.prove(connection.getChannel(), payload.readString());
            case GUEST -> IdentityController.admitGuest(connection.getChannel(), payload.readString(), payload.readString());
            case IDENTITY -> IdentityController.request(connection.getChannel(), connection.getAddress(), payload.readString(), payload.readString());
            case LOGOUT -> handleLogout(connection, payload);

            // TOKEN belongs to game servers, LOGGED_IN to the hub.
            case null, default -> connection.reject("sent an invalid account opcode");
        }
    }

    /**
     * Ends the client's login.
     * @param connection The connection that sent the request.
     * @param payload The rest of the packet after the opcode.
     */

    private void handleLogout(Connection connection, InputBuffer payload) {
        String token = connection.readToken(payload);

        // An invalid token already closed the connection.
        if (token != null) AccountController.logout(connection.getChannel(), token);
    }
}
