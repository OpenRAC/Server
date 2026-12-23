package com.openrac.hub.net.packets.in;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.party.GameResult;
import com.openrac.common.net.packets.model.servers.ServerDetails;
import com.openrac.common.system.constants.AdminConstants;
import com.openrac.common.system.constants.StatsConstants;
import com.openrac.common.utils.Clock;
import com.openrac.common.utils.Utils;
import com.openrac.hub.controllers.AccountController;
import com.openrac.hub.controllers.ReplicaController;
import com.openrac.hub.controllers.ServerController;
import com.openrac.hub.controllers.StatsController;
import com.openrac.hub.net.Connection;
import com.openrac.hub.net.packets.model.IncomingPacket;
import com.openrac.hub.system.constants.ConnectionConstants;

/**
 * Runs a registered server's heartbeat, its leaving, its session checks and its game results.
 */

public class IncomingHubPacket extends IncomingPacket {
    /**
     * Creates the packet; only a connection that is known may use the hub link.
     */

    public IncomingHubPacket() {
        super(true);
    }

    /**
     * Reads the opcode and runs it.
     * @param connection The connection that sent the packet.
     * @param payload The hub packet's payload.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        // Only a registered server speaks on the hub link.
        if (connection.getServer() == null) {
            connection.reject("sent HUB without registering");
            return;
        }

        switch (Opcodes.Hub.get(payload.readUnsignedByte())) {
            case STATUS -> handleStatus(connection, payload);
            case CLOSING -> ServerController.remove(connection.getServer());
            case VERIFY -> handleVerify(connection, payload);
            case NAME_SNAPSHOT -> handleNameSnapshot(connection, payload);
            case NAMES -> ReplicaController.sendEntries(connection.getChannel(), payload.readLong());
            case RESULT -> handleResult(connection, payload);

            // The rest only the hub sends.
            case null, default -> connection.reject("sent an invalid hub opcode");
        }
    }

    /**
     * Takes a heartbeat.
     * @param connection The connection of the server.
     * @param payload The STATUS payload after its opcode.
     */

    private void handleStatus(Connection connection, InputBuffer payload) {
        int players = payload.readInt();
        int parties = payload.readInt();
        boolean extended = connection.getServer().hasCapability(AdminConstants.SERVER_DETAILS) && payload.size() > 0;
        ServerDetails details = extended ? ServerDetails.read(payload) : null;

        // Negative counts only come from a broken server.
        if (players < 0 || parties < 0 || payload.size() != 0) {
            connection.reject("sent invalid status");
            return;
        }

        ServerController.updateStatus(connection.getServer(), players, parties, Clock.now(), details);
    }

    /**
     * Checks a player's session token for a game server.
     * @param connection The connection of the server.
     * @param payload The VERIFY payload after its opcode.
     */

    private void handleVerify(Connection connection, InputBuffer payload) {
        int request = payload.readInt();
        String token = connection.readToken(payload);

        // An invalid token already closed the connection.
        if (token != null) AccountController.verify(connection.getChannel(), request, token);
    }

    /**
     * Sends the whole name directory to a server that fell too far behind.
     * @param connection The connection of the server.
     * @param payload The NAME_SNAPSHOT payload after its opcode, which is empty.
     */

    private void handleNameSnapshot(Connection connection, InputBuffer payload) {
        // Older servers read the log entry by entry.
        if (payload.size() != 0 || !connection.getServer().hasCapability(AdminConstants.NAME_SNAPSHOT)) {
            connection.reject("sent an invalid name snapshot request");
            return;
        }

        ReplicaController.sendSnapshot(connection.getChannel());
    }

    /**
     * Stores a game a server reports as finished.
     * @param connection The connection of the server.
     * @param payload The RESULT payload after its opcode.
     */

    private void handleResult(Connection connection, InputBuffer payload) {
        GameResult result = GameResult.read(payload, StatsConstants.MAX_RESULT_PLAYERS);

        // An oversized scoreboard or bad family means a broken server.
        if (result == null || !Utils.isWord(result.family(), StatsConstants.MAX_FAMILY_LENGTH) || result.name().length() > ConnectionConstants.MAX_NAME_LENGTH) {
            connection.reject("sent an invalid game result");
            return;
        }

        StatsController.addGame(connection.getServer(), connection.getChannel(), result);
    }
}
