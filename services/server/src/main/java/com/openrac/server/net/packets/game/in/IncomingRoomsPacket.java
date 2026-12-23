package com.openrac.server.net.packets.game.in;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.server.controllers.LobbyController;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.system.constants.ChatConstants;

import java.nio.BufferUnderflowException;
import java.util.HashSet;
import java.util.Set;

/**
 * Reads what a player does in the public rooms: change rooms, block players and measure the way
 * to its party's host.
 */

public class IncomingRoomsPacket extends IncomingPacket {
    /**
     * Creates the packet, with a budget large enough for a host that answers every member.
     */

    public IncomingRoomsPacket() {
        super(true, Connection::getRoomLimit);
    }

    /**
     * Reads the opcode and runs it.
     * @param connection The connection that sent the request.
     * @param payload The rooms packet's payload.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        Session session = connection.getSession();
        Opcodes.RoomRequest opcode = Opcodes.RoomRequest.get(payload.readUnsignedByte());

        // A number of the wrong size is not one of these requests.
        if (opcode == null || !hasLength(opcode, payload.size())) throw new BufferUnderflowException();

        switch (opcode) {
            case SWITCH -> LobbyController.change(session, payload.readUnsignedByte());
            case BLOCKS -> LobbyController.setBlocks(session, readBlocks(payload));
            case PROBE -> LobbyController.sendProbe(session, payload.readLong());
            case ECHO -> handleEcho(session, payload);
        }
    }

    /**
     * Returns a member's clock sample.
     * @param session The host.
     * @param payload The rest of the request.
     */

    private static void handleEcho(Session session, InputBuffer payload) {
        int target = payload.readInt();

        // Session ids start from one.
        if (target <= 0) throw new BufferUnderflowException();

        LobbyController.returnProbe(session, target, payload.readLong());
    }

    /**
     * Reads the players a session has blocked. Negative entries name guest sessions, positive ones
     * verified accounts.
     * @param payload The rest of the request.
     * @return The players, each once.
     */

    private static Set<Long> readBlocks(InputBuffer payload) {
        int count = payload.readUnsignedByte();

        // The list is as long as it says, within the limit.
        if (count > ChatConstants.MAX_BLOCKS || payload.size() != count * Long.BYTES) throw new BufferUnderflowException();

        Set<Long> blocks = new HashSet<>();

        for (int i = 0; i < count; i++) {
            long player = payload.readLong();

            // No session id is that large, and nobody is blocked twice.
            if (player == 0 || player < -Integer.MAX_VALUE || !blocks.add(player)) throw new BufferUnderflowException();
        }

        return blocks;
    }

    /**
     * @param opcode A request.
     * @param length The bytes that follow its opcode.
     * @return Whether the request can have that length, which a block list checks itself.
     */

    private static boolean hasLength(Opcodes.RoomRequest opcode, int length) {
        return switch (opcode) {
            case SWITCH -> length == 1;
            case BLOCKS -> true;
            case PROBE -> length == Long.BYTES;
            case ECHO -> length == Integer.BYTES + Long.BYTES;
        };
    }
}
