package com.openrac.server.net.packets.game.in;

import com.openrac.common.net.limits.RateLimit;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.system.constants.RoomConstants;
import com.openrac.common.utils.Clock;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.controllers.AdmissionController;
import com.openrac.server.controllers.HostController;
import com.openrac.server.controllers.IntegrityController;
import com.openrac.server.controllers.ListingController;
import com.openrac.server.controllers.MembershipController;
import com.openrac.server.controllers.ModerationController;
import com.openrac.server.controllers.PartyController;
import com.openrac.server.controllers.ResumeController;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.system.constants.PartyConstants;
import com.openrac.server.system.constants.SessionConstants;

import java.nio.BufferUnderflowException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Runs a party request: create, join, find, list, advert, kick, host handover, resume, leave, the
 * host's match state and a client's map load. Requests that carry a policy version are read by
 * {@link PolicyRequests}.
 */

public class IncomingPartyPacket extends IncomingPacket {
    private final IncomingActionPacket action = new IncomingActionPacket();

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

        // Whoever may not ask was told so.
        if (!isAllowed(connection.getSession(), opcode)) return;

        switch (opcode) {
            case ACTION -> action.handle(connection, payload);
            case CREATE2, JOIN2, LIST2, CHANNEL2, RESERVED -> PolicyRequests.receive(connection.getSession(), opcode, payload);
            case CREATE -> handleCreate(connection, payload);
            case JOIN -> handleJoin(connection, payload);
            case FIND -> handleFind(connection, payload);
            case LIST -> handleList(connection, payload);
            case ADVERT -> handleAdvert(connection, payload);
            case KICK -> MembershipController.kick(connection.getSession(), payload.readInt());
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
     * @param payload The whole request, still unread.
     * @return Its opcode byte, which stays to be read.
     */

    private static int peekOpcode(InputBuffer payload) {
        return Byte.toUnsignedInt(payload.buffer().get(payload.buffer().position()));
    }

    /**
     * Opens a party the session hosts.
     * @param connection The connection that sent the request.
     * @param payload The rest of the request.
     */

    private void handleCreate(Connection connection, InputBuffer payload) {
        // Clients from before descriptions send an empty body.
        String description = payload.size() > 0 ? PartyFields.cleanDescription(payload.readString()) : "";
        String family = PartyFields.readFamily(connection, payload);
        int players = PartyFields.readPlayers(connection, payload);

        // Older clients take their family's size.
        int size = payload.size() > 0 ? payload.readUnsignedByte() : 0;

        // A broken field closed the connection.
        if (family == null || players < 0) return;

        // No game can play in another's rooms.
        if (PartyFields.refuseOther(connection.getSession(), PartyFields.orDefault(family))) return;

        PartyController.create(connection.getSession(), description, PartyFields.orDefault(family), players, size);
    }

    /**
     * Joins a party by its code.
     * @param connection The connection that sent the request.
     * @param payload The rest of the request.
     */

    private void handleJoin(Connection connection, InputBuffer payload) {
        String code = payload.readString();
        String family = PartyFields.readFamily(connection, payload);
        int players = PartyFields.readPlayers(connection, payload);

        // A broken field closed the connection.
        if (family == null || players < 0) return;

        // No game can play in another's rooms.
        if (PartyFields.refuseOther(connection.getSession(), PartyFields.orDefault(family))) return;

        // A client from before families is told only what it can read.
        MembershipController.join(connection.getSession(), code, family.isEmpty() ? null : family, players);
    }

    /**
     * Finds an open party of a family.
     * @param connection The connection that sent the request.
     * @param payload The rest of the request.
     */

    private void handleFind(Connection connection, InputBuffer payload) {
        String family = PartyFields.readFamily(connection, payload);
        int players = PartyFields.readPlayers(connection, payload);

        // A broken field closed the connection.
        if (family == null || players < 0) return;

        // No game can play in another's rooms.
        if (PartyFields.refuseOther(connection.getSession(), PartyFields.orDefault(family))) return;

        MembershipController.find(connection.getSession(), PartyFields.orDefault(family), players);
    }

    /**
     * Lists the open parties of a family.
     * @param connection The connection that sent the request.
     * @param payload The rest of the request.
     */

    private void handleList(Connection connection, InputBuffer payload) {
        String family = PartyFields.readFamily(connection, payload);

        // Older clients stop at the family.
        int flags = payload.size() > 0 ? payload.readUnsignedByte() : 0;

        // A broken family closed the connection.
        if (family == null || PartyFields.refuseOther(connection.getSession(), PartyFields.orDefault(family))) return;

        ListingController.send(connection.getSession(), PartyFields.orDefault(family), (flags & RoomConstants.LIST_ADVERTS) != 0);
    }

    /**
     * Sets the advert the party lists.
     * @param connection The connection that sent the request.
     * @param payload The rest of the request.
     */

    private void handleAdvert(Connection connection, InputBuffer payload) {
        byte[] advert = payload.readRemainingBytes();

        // An advert past the limit only comes from a broken client.
        if (advert.length > PartyConstants.MAX_ADVERT_LENGTH) {
            connection.reject("sent an oversized advert");
            return;
        }

        ListingController.setAdvert(connection.getSession(), advert);
    }

    /**
     * Names the members the host would hand over to, or gives the role back.
     * @param connection The connection that sent the request.
     * @param payload The rest of the request.
     */

    private void handleHostChanged(Connection connection, InputBuffer payload) {
        boolean declines = payload.readUnsignedByte() != 0;
        int count = payload.readUnsignedByte();
        List<Integer> successors = new ArrayList<>();

        for (int i = 0; i < count; i++) successors.add(payload.readInt());

        // A new host that cannot take the role names nobody.
        if (declines) HostController.decline(connection.getSession());
        else HostController.setSuccessors(connection.getSession(), successors);
    }

    /**
     * Takes a held session back onto this connection.
     * @param connection The connection that sent the request.
     * @param payload The rest of the request.
     */

    private void handleResume(Connection connection, InputBuffer payload) {
        Session session = connection.getSession();
        String code = payload.readStrictString(PartyConstants.CODE_LENGTH).toUpperCase(Locale.ROOT);

        // The session id, its token and from newer games the packet count.
        if (payload.size() != Integer.BYTES + Long.BYTES && payload.size() != 2 * Integer.BYTES + Long.BYTES) throw new BufferUnderflowException();

        int id = payload.readInt();
        long token = payload.readLong();
        int received = payload.size() == 0 ? SessionConstants.NO_PACKET_COUNT : Math.max(0, payload.readInt());
        Session held = ResumeController.resume(session, code, id, token, received);

        // A slot given up on, or a token not this player's.
        if (held == null) AdmissionController.refuse(session, Opcodes.Error.RESUME_REFUSED);
        else connection.setSession(held);
    }

    /**
     * Takes the session out of its party.
     * @param connection The connection that sent the request.
     */

    private void handleLeave(Connection connection) {
        Session session = connection.getSession();

        // Leaving nothing is worth telling the client about.
        if (!MembershipController.leave(session)) session.send(new ErrorPacket(Opcodes.Error.NOT_IN_PARTY));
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

        HostController.setState(connection.getSession(), state, (flags & RoomConstants.STATE_ADMITS_JOINS) != 0);
    }

    /**
     * Lets a client be silent while it loads a map, within the server's limit. Zero ends it.
     * @param connection The connection that sent the request.
     * @param payload The rest of the request.
     */

    private void handleLoading(Connection connection, InputBuffer payload) {
        Session session = connection.getSession();
        int seconds = Math.min(payload.readUnsignedShort(), SessionConstants.LOAD_IDLE_SECONDS);

        // Zero means the client finished loading.
        if (seconds == 0) IntegrityController.ready(session, Clock.now());

        // The loading window only lasts as long as the client asked for.
        session.getPresence().setLoadingUntil(seconds == 0 ? 0 : Clock.now() + seconds * 1000L);

        Log.info(SessionController.describe(session) + " is " + (seconds == 0 ? "done loading." : "loading for up to " + seconds + " s."));
    }

    /**
     * Picks the bucket a request draws from. A newer client's control round trips get their own,
     * and a player can always leave: a lost LEAVE would keep it in a game it has already left.
     * @param connection The connection that sent the request.
     * @param payload The whole request, still unread.
     * @return The bucket, or null for no limit.
     */

    @Override
    public RateLimit getRateLimit(Connection connection, InputBuffer payload) {
        // An empty request is refused when it is read.
        if (payload.size() == 0) return getRateLimit(connection);

        Session session = connection.getSession();

        return switch (Opcodes.Party.get(peekOpcode(payload))) {
            case LIST2, RESERVED, CHANNEL2, ACTION -> session.hasFilters() ? connection.getAdmissionLimit() : getRateLimit(connection);
            case LEAVE -> session.getParty() == null ? getRateLimit(connection) : null;
            case null, default -> getRateLimit(connection);
        };
    }

    /**
     * Checks whether a session may make a request at all.
     * @param session The session asking.
     * @param opcode What it asks for, or null for an unknown opcode.
     * @return Whether it may. When not, it was told why.
     */

    private static boolean isAllowed(Session session, Opcodes.Party opcode) {
        boolean entering = opcode == Opcodes.Party.CREATE || opcode == Opcodes.Party.FIND || opcode == Opcodes.Party.JOIN;

        // Unlocking the server and coming back are what admit a session.
        if (opcode != Opcodes.Party.CHANNEL2 && opcode != Opcodes.Party.RESUME && !AdmissionRules.isAdmitted(session)) {
            AdmissionController.refuse(session, Opcodes.Error.PARTY_NOT_FOUND);
            return false;
        }

        // Everything else is the same for old and new clients.
        if (!entering) return true;

        // Newer clients enter through a reservation.
        if (session.hasFilters()) {
            AdmissionController.refuse(session, Opcodes.Error.POLICY_CHANGED);
            return false;
        }

        // Verified identities share the same cooldown across old and new clients.
        if (!session.getPlayerKey().isEmpty() && !AdmissionController.begin(session, Clock.now())) {
            AdmissionController.refuse(session, Opcodes.Error.PARTY_NOT_FOUND);
            return false;
        }

        return true;
    }
}
