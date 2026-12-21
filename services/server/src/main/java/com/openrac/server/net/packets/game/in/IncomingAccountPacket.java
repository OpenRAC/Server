package com.openrac.server.net.packets.game.in;

import com.openrac.identity.Login;
import com.openrac.identity.ServerKeys;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.server.Constants;
import com.openrac.server.PlayerLogin;
import com.openrac.server.hub.HubController;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.utils.Utils;

/**
 * Handles the game server's own login challenge and legacy token verification.
 */

public class IncomingAccountPacket extends IncomingPacket {
    /**
     * Creates the packet; a token is proved once, so it shares the party limit.
     */

    public IncomingAccountPacket() {
        super(true, Connection::getPartyLimit);
    }

    /**
     * Reads the opcode and runs it.
     * @param connection The connection asking to log in.
     * @param payload The account packet's payload.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        switch (Opcodes.Account.get(payload.readUnsignedByte())) {
            case TOKEN -> handleToken(connection, payload);
            case BEGIN -> Login.begin(connection.getChannel(), ServerKeys.forChannel(connection.getChannel()), Login.Role.GAME);
            case PROOF -> PlayerLogin.prove(connection.getSession(), payload.readString());
            case GUEST -> PlayerLogin.guest(connection.getSession(), payload.readString(), payload.readString());
            // Hub-only opcodes have no business on a game connection.
            case null, default -> connection.reject("sent an account opcode only the hub takes");
        }
    }

    /**
     * Asks the hub whose session the token is.
     * @param connection The connection asking to log in.
     * @param payload The rest of the packet.
     */

    private void handleToken(Connection connection, InputBuffer payload) {
        String token = payload.readString();

        /* A token past the limit is no token the hub gave out.
         * A session that already holds a player key never needs one. */
        if (!Utils.isValid(token, Constants.MAX_TOKEN_LENGTH) || !connection.getSession().getPlayerKey().isEmpty()) {
            connection.reject("sent an invalid token");
            return;
        }

        HubController.verify(connection.getSession(), token);
    }
}
