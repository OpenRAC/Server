package com.openrac.server.net.packets.game.in;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.system.constants.CustomMapConstants;
import com.openrac.server.controllers.DownloadController;
import com.openrac.server.controllers.MapController;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;

import java.nio.BufferUnderflowException;

/**
 * Reads what a client says about custom maps: the room's map and its own progress on the game
 * link, and the one request of a download's own connection.
 */

public class IncomingMapsPacket extends IncomingPacket {
    /**
     * Creates the packet. A download comes without any HELLO.
     */

    public IncomingMapsPacket() {
        super(false, Connection::getMapLimit);
    }

    /**
     * Reads the opcode and runs it.
     * @param connection The connection that sent it.
     * @param payload The maps packet's payload.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        Opcodes.Maps opcode = Opcodes.Maps.get(payload.readUnsignedByte());
        Session session = connection.getSession();
        boolean allowed = session == null ? opcode == Opcodes.Maps.GET && MapController.isOpen() && AdmissionRules.isSecure(connection.getChannel())
                : session.getClient().hasMaps();

        // Clients stay silent until an offer, and downloads need TLS.
        if (!allowed) {
            connection.reject("sent MAPS without an offer");
            return;
        }

        switch (opcode) {
            case GET -> handleGet(connection, payload);
            case ROOM_MAP -> handleRoomMap(session, payload);
            case PROGRESS -> handleProgress(connection, payload);
            // The rest only the server sends.
            case null, default -> connection.reject("sent an invalid maps opcode");
        }
    }

    /**
     * Starts a download.
     * @param connection The connection that asked.
     * @param payload The ticket, the file's SHA-256 and the first byte wanted.
     */

    private static void handleGet(Connection connection, InputBuffer payload) {
        // A file would hold up the game on its own link.
        if (connection.getSession() != null) {
            connection.reject("asked for a map on its game link");
            return;
        }

        requireSize(payload, CustomMapConstants.TICKET_BYTES + CustomMapConstants.HASH_BYTES + Integer.BYTES);

        byte[] ticket = new byte[CustomMapConstants.TICKET_BYTES];
        byte[] digest = new byte[CustomMapConstants.HASH_BYTES];

        payload.buffer().get(ticket).get(digest);
        DownloadController.start(connection, ticket, digest, Integer.toUnsignedLong(payload.readInt()));
    }

    /**
     * Picks the room's map.
     * @param session The session asking.
     * @param payload The map's number.
     */

    private static void handleRoomMap(Session session, InputBuffer payload) {
        requireSize(payload, Short.BYTES);
        MapController.setRoomMap(session, payload.readUnsignedShort());
    }

    /**
     * Notes how far the client is with the room's map.
     * @param connection The connection that said so.
     * @param payload The map's number and the state.
     */

    private static void handleProgress(Connection connection, InputBuffer payload) {
        requireSize(payload, Short.BYTES + Byte.BYTES);

        int number = payload.readUnsignedShort();
        int state = payload.readUnsignedByte();

        // The others would not know what to show.
        if (state > CustomMapConstants.STATE_PERCENT && state != CustomMapConstants.STATE_READY && state != CustomMapConstants.STATE_FAILED) {
            connection.reject("sent an invalid map state");
            return;
        }

        MapController.setProgress(connection.getSession(), number, state);
    }

    /**
     * Refuses a request with too few or too many bytes, like any malformed packet.
     * @param payload The rest of the request.
     * @param size The bytes it must have.
     */

    private static void requireSize(InputBuffer payload, int size) {
        // The packet handler closes the connection on this.
        if (payload.size() != size) throw new BufferUnderflowException();
    }
}
