package com.openrac.server.net.packets.game.in;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.utils.Utils;
import com.openrac.common.utils.auth.LoginProof;
import com.openrac.common.utils.auth.ServerKeys;
import com.openrac.server.controllers.BotController;
import com.openrac.server.controllers.LoginController;
import com.openrac.server.controllers.TokenController;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.system.constants.BotConstants;
import com.openrac.server.system.constants.SessionConstants;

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
            case BEGIN -> LoginProof.begin(connection.getChannel(), ServerKeys.forChannel(connection.getChannel()), LoginProof.Role.GAME);
            case PROOF -> LoginController.prove(connection.getSession(), payload.readString());
            case GUEST -> LoginController.guest(connection.getSession(), payload.readString(), payload.readString());
            case BOT -> BotController.logIn(connection.getSession(), payload.readStrictString(BotConstants.TICKET_BYTES * 2));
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
        if (!Utils.isValid(token, SessionConstants.MAX_TOKEN_LENGTH) || !connection.getSession().getPlayerKey().isEmpty()) {
            connection.reject("sent an invalid token");
            return;
        }

        TokenController.verify(connection.getSession(), token);
    }
}
