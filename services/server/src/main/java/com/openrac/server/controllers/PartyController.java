package com.openrac.server.controllers;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.admin.AdminAction;
import com.openrac.common.net.packets.model.admin.AdminCommand;
import com.openrac.common.net.packets.model.events.EventKind;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.utils.Utils;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.game.party.KickReason;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.party.PartyPolicy;
import com.openrac.server.game.party.PartySerializer;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.PartyConstants;

import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Opens, finds and closes the parties of this server.
 *
 * This class's monitor is the membership lock of the whole server. Sessions arrive on different
 * worker threads, so every change to who is where runs under it, and a join can never race a full
 * party or a leaving host. The other controllers that share this state (membership, reservations,
 * resuming, host changes, votes, invitations, public rooms, chat, rosters and the sweep) take the
 * same monitor, always before a party's own. Methods without a lock of their own are called with
 * it held.
 */

public class PartyController {
    // Kept in creation order, so match finding fills the oldest party first.
    private static final Map<String, Party> parties = new LinkedHashMap<>();

    private static final SecureRandom random = new SecureRandom(); // Codes must not be predictable.

    /**
     * Creates a party hosted by the session and sends it the party's details.
     * @param session The session creating the party.
     * @param description The sanitised description to list it under.
     * @param family The session's game family.
     * @param players The game slots the session's console fills.
     * @param size The game slots the host asks for, 0 for its family's.
     */

    public static synchronized void create(Session session, String description, String family, int players, int size) {
        // A session belongs to one party at a time.
        if (refuseMember(session)) return;

        session.getClient().setPlayers(players);
        open(session, description, family, size, null);
    }

    /**
     * Tells a session that is in a party already that it cannot enter another.
     * @param session The session asking.
     * @return Whether it is in one.
     */

    static boolean refuseMember(Session session) {
        // A session plays in one party at a time.
        if (session.getParty() == null) return false;

        session.send(new ErrorPacket(Opcodes.Error.ALREADY_IN_PARTY));

        return true;
    }

    /**
     * Makes the session the host of a new party and sends it the party's details.
     * @param session The session hosting.
     * @param description The sanitised description to list it under.
     * @param family The session's game family, which the party keeps.
     * @param asked The game slots the host asks for, 0 for its family's.
     * @param policy Who may join and how, or null for an older client.
     */

    static void open(Session session, String description, String family, int asked, PartyPolicy policy) {
        // Creating a party and finding none share this gate.
        if (!canOpen(session)) {
            AdmissionController.refuse(session, Opcodes.Error.TRY_LATER);
            return;
        }

        int size = limitSize(session, family, asked);

        // Older games of other families always hosted their own local players.
        if (session.getPlayers() > size && (policy != null || family.equals(PartyConstants.VERSIONED_FAMILY))) {
            AdmissionController.refuse(session, Opcodes.Error.PARTY_FULL);
            return;
        }

        Party party = new Party(generateCode(), session, description, family, Math.max(size, session.getPlayers()));

        // Older clients open a party anybody may join.
        if (policy != null) {
            party.getSettings().apply(policy, session.hasAdminProtocol());

            // Watching for idle players is the creator's choice.
            if (policy.removesIdle()) party.getConduct().enableIdleRule();
        }

        ReservationController.cancel(session);
        parties.put(party.getCode(), party);
        TelemetryController.logEvent(EventKind.ROOM, session, party, "CREATED", 0);
        LobbyController.leave(session);
        session.setParty(party);

        Log.info(SessionController.describe(session) + " is hosting party " + party.getCode() + " (" + family + ", " + party.getSize() + " slots, "
                + session.getClient().getLabel() + ").");

        session.send(new PartyPacket(Opcodes.Party.INFO, PartySerializer.serializeInfo(party)));
        MembershipController.sendSlots(party, null);
        party.publishRoster();
        BotController.offer(session);
    }

    /**
     * @param session The session hosting.
     * @param family Its game family.
     * @param asked The game slots it asks for, 0 for its family's.
     * @return The game slots its party gets.
     */

    private static int limitSize(Session session, String family, int asked) {
        int size = PartyConstants.getPartySize(family);
        int width = session.getClient().getWidth();

        // A host may ask for fewer slots than its family, never more.
        if (asked > 0) size = Math.min(size, asked);

        // Nor more than its own game shows.
        if (width > 0) size = Math.min(size, width);

        return size;
    }

    /**
     * Picks a join code no open party uses.
     * @return The new code.
     */

    private static String generateCode() {
        StringBuilder code = new StringBuilder(PartyConstants.CODE_LENGTH);

        // Draw again on the rare clash with an open party.
        while (code.isEmpty() || parties.containsKey(code.toString())) {
            code.setLength(0);

            for (int i = 0; i < PartyConstants.CODE_LENGTH; i++)
                code.append(PartyConstants.CODE_ALPHABET.charAt(random.nextInt(PartyConstants.CODE_ALPHABET.length())));
        }

        return code.toString();
    }

    /**
     * Ends a party for everybody in it and takes them back to the public rooms.
     * @param party The party.
     */

    static void close(Party party) {
        party.getMatch().finish();
        parties.remove(party.getCode());

        // Without a host there is no game left to link to.
        for (Session member : party.getMembers()) member.setParty(null);

        party.broadcast(new PartyPacket(Opcodes.Party.END));

        for (Session member : party.getMembers()) LobbyController.enter(member);
    }

    /**
     * Closes a party for an administrator. Its players are told first and then leave one by one.
     * @param party The party.
     */

    private static void closeForPanel(Party party) {
        party.getMatch().finish();
        parties.remove(party.getCode());

        TelemetryController.logEvent(EventKind.ROOM, party.getHost(), party, "CLOSED", 0);
        party.broadcast(new PartyPacket(Opcodes.Party.END));

        // The end has to arrive before anything that leaving sends.
        for (Session member : party.getMembers()) {
            member.setParty(null);
            LobbyController.enter(member);
        }
    }

    /**
     * Runs the hub's action on one party.
     * @param command The action, for an exact session or for the whole party.
     * @return What the hub is told, once the change is made.
     */

    public static synchronized String moderate(AdminCommand command) {
        Party party = parties.get(command.room());

        // It may have ended while the command was on its way.
        if (party == null) return "ROOM_NOT_FOUND";

        // Closing needs no session.
        if (command.action() == AdminAction.CLOSE) {
            closeForPanel(party);

            return "OK";
        }

        for (Session member : party.getMembers()) {
            // The command names one member.
            if (member.getId() != command.session()) continue;

            // Administrative kicks can also remove the host.
            MembershipController.eject(member, KickReason.PANEL);

            return "OK";
        }

        return "MEMBER_NOT_FOUND";
    }

    /**
     * @param code A join code.
     * @return Whether an open party uses the code.
     */

    public static synchronized boolean exists(String code) {
        return parties.containsKey(code);
    }

    /**
     * @param session A session.
     * @return Whether it may open a party: the server takes any, its rules admit it, it has none
     * open and its address not too many.
     */

    private static boolean canOpen(Session session) {
        String address = Utils.getAddress(session.getChannel().remoteAddress());
        String subject = session.getSubject();

        // A draining server and a banned player open nothing.
        if (!RegionController.canHost() || !AdmissionRules.isAdmitted(session)) return false;

        // One open party per player, wherever its host role went.
        if (parties.values().stream().anyMatch(party -> party.getCreator().isPresent(subject))) return false;

        return address.isEmpty()
                || parties.values().stream().filter(party -> party.getCreator().getAddress().equals(address)).count() < PartyConstants.MAX_GAMES_PER_IP;
    }

    /**
     * @param code A join code.
     * @return The party that uses it, or null.
     */

    static synchronized Party get(String code) {
        return parties.get(code);
    }

    /**
     * @return Parties in creation order, including those awaiting resume.
     */

    public static synchronized List<Party> getParties() {
        return List.copyOf(parties.values());
    }

    /**
     * @return How many parties are open.
     */

    public static synchronized int getCount() {
        return parties.size();
    }
}
