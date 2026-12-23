package com.openrac.server.net.packets.game.in;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.MatchState;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.out.ErrorPacket;
import com.openrac.server.Constants;
import com.openrac.server.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.moderation.AdminService;
import com.openrac.server.party.AdmissionPolicy;
import com.openrac.server.party.PartyController;
import com.openrac.utils.Clock;
import com.openrac.utils.logger.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Runs a party request: create, join, find, list, advert, kick, host handover, resume, leave, the
 * host's match state and a client's map load.
 */

public class IncomingPartyPacket extends IncomingPacket {
    /**
     * Creates the packet, limited like every party request.
     */

    public IncomingPartyPacket() {
        super(true, Connection::getPartyLimit);
    }

    /**
     * Reads the opcode and runs it.
     * @param connection The connection that sent the request.
     * @param payload The party packet's payload.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        Opcodes.Party opcode = Opcodes.Party.get(payload.readUnsignedByte());

        Session session = connection.getSession();
        if (opcode != Opcodes.Party.CHANNEL2 && opcode != Opcodes.Party.RESUME && !AdmissionPolicy.admitted(session)) {
            AdmissionPolicy.refuse(session, Opcodes.Error.PARTY_NOT_FOUND);
            return;
        }
        if (session.filters() && (opcode == Opcodes.Party.CREATE || opcode == Opcodes.Party.FIND || opcode == Opcodes.Party.JOIN)) {
            AdmissionPolicy.refuse(session, Opcodes.Error.POLICY_CHANGED);
            return;
        }
        // Verified identities share the same cooldown across old and new clients.
        if (!session.getPlayerKey().isEmpty() && (opcode == Opcodes.Party.CREATE || opcode == Opcodes.Party.FIND || opcode == Opcodes.Party.JOIN)
                && !AdmissionPolicy.begin(session, com.openrac.utils.Clock.now())) {
            AdmissionPolicy.refuse(session, Opcodes.Error.PARTY_NOT_FOUND);
            return;
        }
        switch (opcode) {
            case ACTION -> AdminService.receive(session, payload);
            case CREATE2, JOIN2, LIST2, CHANNEL2, RESERVED -> AdmissionPolicy.receive(session, opcode, payload);
            case CREATE -> handleCreate(connection, payload);
            case JOIN -> handleJoin(connection, payload);
            case FIND -> handleFind(connection, payload);
            case LIST -> handleList(connection, payload);
            case ADVERT -> handleAdvert(connection, payload);
            case KICK -> PartyController.kick(connection.getSession(), payload.readInt());
            case HOST_CHANGED -> handleHostChanged(connection, payload);
            case RESUME -> handleResume(connection, payload);
            case LEAVE -> handleLeave(connection);
            case STATE -> handleState(connection, payload);
            case LOADING -> handleLoading(connection, payload);

            // The rest are notices only the server sends.
            case null, default -> connection.reject("sent an invalid party opcode");
        }
    }

    /**
     * Opens a party the session hosts.
     * @param connection The connection that sent the request.
     * @param payload The rest of the request.
     */

    private void handleCreate(Connection connection, InputBuffer payload) {
        // Clients from before descriptions send an empty body.
        String description = payload.size() > 0 ? sanitizeDescription(payload.readString()) : "";
        String family = connection.readFamily(payload);
        int players = readPlayers(connection, payload);

        // Older clients take their family's size.
        int size = payload.size() > 0 ? payload.readUnsignedByte() : 0;

        // A broken field closed the connection.
        if (family == null || players < 0) return;

        PartyController.create(connection.getSession(), description, Connection.orDefault(family), players, size);
    }

    /**
     * Joins a party by its code.
     * @param connection The connection that sent the request.
     * @param payload The rest of the request.
     */

    private void handleJoin(Connection connection, InputBuffer payload) {
        String code = payload.readString();
        String family = connection.readFamily(payload);
        int players = readPlayers(connection, payload);

        // A broken field closed the connection.
        if (family == null || players < 0) return;

        // A client from before families is told only what it can read.
        PartyController.join(connection.getSession(), code, family.isEmpty() ? null : family, players);
    }

    /**
     * Finds an open party of a family.
     * @param connection The connection that sent the request.
     * @param payload The rest of the request.
     */

    private void handleFind(Connection connection, InputBuffer payload) {
        String family = connection.readFamily(payload);
        int players = readPlayers(connection, payload);

        // A broken field closed the connection.
        if (family == null || players < 0) return;

        PartyController.find(connection.getSession(), Connection.orDefault(family), players);
    }

    /**
     * Lists the open parties of a family.
     * @param connection The connection that sent the request.
     * @param payload The rest of the request.
     */

    private void handleList(Connection connection, InputBuffer payload) {
        String family = connection.readFamily(payload);
        // Older clients stop at the family.
        int flags = payload.size() > 0 ? payload.readUnsignedByte() : 0;

        if (family != null) PartyController.list(connection.getSession(), Connection.orDefault(family), (flags & NetworkConstants.LIST_ADVERTS) != 0);
    }

    /**
     * Sets the advert the party lists.
     * @param connection The connection that sent the request.
     * @param payload The rest of the request.
     */

    private void handleAdvert(Connection connection, InputBuffer payload) {
        byte[] advert = payload.readRemainingBytes();

        // An advert past the limit only comes from a broken client.
        if (advert.length > Constants.MAX_ADVERT_LENGTH) {
            connection.reject("sent an oversized advert");
            return;
        }

        PartyController.advert(connection.getSession(), advert);
    }

    /**
     * Names the members the host would hand over to.
     * @param connection The connection that sent the request.
     * @param payload The rest of the request.
     */

    private void handleHostChanged(Connection connection, InputBuffer payload) {
        boolean decline = payload.readUnsignedByte() != 0;
        int count = payload.readUnsignedByte();
        List<Integer> ids = new ArrayList<>();

        for (int i = 0; i < count; i++) ids.add(payload.readInt());

        PartyController.successors(connection.getSession(), decline, ids);
    }

    /**
     * Takes a held session back onto this connection.
     * @param connection The connection that sent the request.
     * @param payload The rest of the request.
     */

    private void handleResume(Connection connection, InputBuffer payload) {
        Session session = connection.getSession();
        String code = payload.readStrictString(6).toUpperCase(Locale.ROOT);
        if (payload.size() != 12) throw new java.nio.BufferUnderflowException();
        Session held = PartyController.resume(session, code, payload.readInt(), payload.readLong());

        // A slot given up on, or a token not this player's.
        if (held == null) AdmissionPolicy.refuse(session, Opcodes.Error.RESUME_REFUSED);
        else connection.setSession(held);
    }

    /**
     * Takes the session out of its party.
     * @param connection The connection that sent the request.
     */

    private void handleLeave(Connection connection) {
        Session session = connection.getSession();

        // Leaving nothing is worth telling the client about.
        if (!PartyController.leave(session)) session.send(new ErrorPacket(Opcodes.Error.NOT_IN_PARTY));
    }

    /**
     * Records the host's word on its match.
     * @param connection The connection that sent the request.
     * @param payload The rest of the request.
     */

    private void handleState(Connection connection, InputBuffer payload) {
        MatchState state = MatchState.get(payload.readUnsignedByte());

        // Without flags, a running match keeps newcomers out.
        int flags = payload.size() > 0 ? payload.readUnsignedByte() : 0;

        // A state this server never defined only comes from a broken client.
        if (state == null) {
            connection.reject("sent an invalid match state");
            return;
        }

        PartyController.state(connection.getSession(), state, (flags & NetworkConstants.STATE_ADMITS_JOINS) != 0);
    }

    /**
     * Lets a client be silent while it loads a map, within the server's limit. Zero ends it.
     * @param connection The connection that sent the request.
     * @param payload The rest of the request.
     */

    private void handleLoading(Connection connection, InputBuffer payload) {
        Session session = connection.getSession();
        int seconds = Math.min(payload.readUnsignedShort(), Constants.LOAD_IDLE_SECONDS);

        // Zero means the client finished loading.
        if (seconds == 0) PartyController.ready(session, Clock.now());

        // The loading window only lasts as long as the client asked for.
        session.setLoadingUntil(seconds == 0 ? 0 : Clock.now() + seconds * 1000L);

        // Zero is logged as done, anything else as a loading deadline.
        Log.info("Session " + session.getId() + " (" + session.getName() + ") is " + (seconds == 0 ? "done loading." : "loading for up to " + seconds + " s."));
    }

    /**
     * Reads how many game slots the asker's console fills, which create, join and find may end
     * with.
     * @param connection The connection that sent the request.
     * @param payload The rest of the request.
     * @return The count, 1 for older clients, or -1 when it was invalid and the connection is closed.
     */

    private static int readPlayers(Connection connection, InputBuffer payload) {
        // Older clients stop before it, with one player each.
        int players = payload.size() > 0 ? payload.readUnsignedByte() : 1;

        // No console has none, or more than a room's local players.
        if (players < 1 || players > Constants.MAX_LOCAL_PLAYERS) {
            connection.reject("sent an invalid player count");
            return -1;
        }

        return players;
    }

    /**
     * Keeps a party description to printable ASCII, trimmed and cut to the limit.
     * @param text The description as the client sent it.
     * @return The description that is listed.
     */

    private static String sanitizeDescription(String text) {
        StringBuilder kept = new StringBuilder();

        // Lists are drawn by clients with a plain font.
        for (char character : text.toCharArray()) if (character >= 0x20 && character <= 0x7E) kept.append(character);

        String trimmed = kept.toString().strip();

        return trimmed.substring(0, Math.min(trimmed.length(), Constants.MAX_DESCRIPTION_LENGTH));
    }
}
