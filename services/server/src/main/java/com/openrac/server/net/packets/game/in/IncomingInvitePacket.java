package com.openrac.server.net.packets.game.in;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.utils.Clock;
import com.openrac.server.controllers.BotController;
import com.openrac.server.controllers.InviteController;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.system.constants.PartyConstants;

import java.nio.BufferUnderflowException;

/**
 * Reads what a player does with invitations: send, accept or decline one, join a friend and list
 * the players online. Every request has one exact size.
 */

public class IncomingInvitePacket extends IncomingPacket {
    /**
     * Creates the packet; the directory and the inbox share the party limit.
     */

    public IncomingInvitePacket() {
        super(true, Connection::getPartyLimit);
    }

    /**
     * Reads the opcode and runs it.
     * @param connection The connection that sent the request.
     * @param payload The invite packet's payload.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        receive(connection.getSession(), payload, Clock.now());
    }

    /**
     * Runs a request as of a given time.
     * @param session The session asking.
     * @param payload The invite packet's payload.
     * @param now The time, as Clock.now().
     */

    static void receive(Session session, InputBuffer payload, long now) {
        Opcodes.InviteRequest opcode = Opcodes.InviteRequest.get(payload.readUnsignedByte());

        // A number of the wrong size is not one of these requests.
        if (opcode == null || payload.size() != getLength(opcode)) throw new BufferUnderflowException();

        switch (opcode) {
            case SEND -> InviteController.invite(session, payload.readInt(), now);
            case ACCEPT -> InviteController.accept(session, payload.readLong(), readPlayers(payload), now);
            case DECLINE -> InviteController.decline(session, payload.readLong());
            case JOIN -> InviteController.join(session, payload.readInt(), readPlayers(payload));
            case DIRECTORY -> handleDirectory(session, payload);
            case BOT_TICKET -> BotController.issue(session, now);
            case BOT_FOLLOW -> BotController.follow(session);
        }
    }

    /**
     * Sends a page of the players online.
     * @param session The session asking.
     * @param payload The rest of the request.
     */

    private static void handleDirectory(Session session, InputBuffer payload) {
        int after = payload.readInt();

        // Session ids are never negative.
        if (after < 0) throw new BufferUnderflowException();

        InviteController.list(session, after, readPlayers(payload));
    }

    /**
     * @param payload The rest of the request.
     * @return The game slots the asker's console fills.
     */

    private static int readPlayers(InputBuffer payload) {
        int players = payload.readUnsignedByte();

        // No console of this game holds more.
        if (players < 1 || players > PartyConstants.MAX_VERSIONED_PLAYERS) throw new BufferUnderflowException();

        return players;
    }

    /**
     * @param opcode A request.
     * @return The bytes that follow its opcode: an id, with the local players where some will come.
     */

    private static int getLength(Opcodes.InviteRequest opcode) {
        return switch (opcode) {
            case SEND -> Integer.BYTES;
            case ACCEPT -> Long.BYTES + 1;
            case DECLINE -> Long.BYTES;
            case JOIN, DIRECTORY -> Integer.BYTES + 1;
            case BOT_TICKET, BOT_FOLLOW -> 0;
        };
    }
}
