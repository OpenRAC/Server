package com.openrac.server.party;

import io.netty.channel.Channel;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.MatchState;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.OutputBuffer;
import com.openrac.net.packets.out.ErrorPacket;
import com.openrac.net.packets.out.PartyPacket;
import com.openrac.net.packets.out.UdpPacket;
import com.openrac.server.Constants;
import com.openrac.server.Session;
import com.openrac.server.SessionRegistry;
import com.openrac.server.chat.LobbyRooms;
import com.openrac.server.hub.RegionAdmin;
import com.openrac.server.hub.Telemetry;
import com.openrac.server.moderation.AdminService;
import com.openrac.server.moderation.ModerationStore;
import com.openrac.server.moderation.Reports;
import com.openrac.server.moderation.Sanctions;
import com.openrac.server.net.SecureDatagram;
import com.openrac.server.relay.RelayStats;
import com.openrac.utils.Clock;
import com.openrac.utils.logger.Log;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Creates, joins and ends parties. Sessions arrive on different worker threads, so every change
 * runs under one class-wide lock, and a join can never race a full party or a leaving host.
 */

public class PartyController {
    // Kept in creation order, so match finding fills the oldest party first.
    private static final Map<String, Party> parties = new LinkedHashMap<>();

    // Unpredictable codes and per-connection reservation challenges.
    private static final LinkedHashMap<Integer, Session> awayLobby = new LinkedHashMap<>();
    private static final SecureRandom random = new SecureRandom();

    /** A short-lived seat hold bound to one identity and room revision. */

    private record Reservation(Party party, int players, int revision, String identity, long token, long until, Session inviter) {}
    private static final Map<Session, Reservation> reservations = new LinkedHashMap<>();
    /* Password derivation can finish after LEAVE or a newer request. Only the original attempt can reserve. */
    private static final Map<Session, Object> verifying = new LinkedHashMap<>();

    private static boolean cancelReservation(Session session) {
        boolean checking = verifying.remove(session) != null;
        return reservations.remove(session) != null || checking;
    }

    static int reserved(Party party, Session except, long now) {
        int count = 0;
        for (Map.Entry<Session, Reservation> entry : reservations.entrySet()) {
            Reservation hold = entry.getValue();
            if (hold.party == party && entry.getKey() != except && hold.until > now && hold.revision == party.revision) count += hold.players;
        }
        return count;
    }

    /** Bind the off-thread verifier to this CREATE. LEAVE and a new request cancel it just like a JOIN. */
    static synchronized void createLocked(Session session, String name, String family, int players, int size, PartyPolicy policy, String secret) {
        cancelReservation(session);
        Object attempt = new Object();
        String identity = AdmissionPolicy.identity(session);
        verifying.put(session, attempt);
        if (!Passwords.compute(session, () -> {
            PartyPolicy locked = policy.lock(secret);
            synchronized (PartyController.class) {
                if (!verifying.remove(session, attempt)) return;
                if (!identity.equals(AdmissionPolicy.identity(session))) AdmissionPolicy.refuse(session, Opcodes.Error.POLICY_CHANGED);
                else create2(session, name, family, players, size, locked);
            }
        })) {
            verifying.remove(session, attempt);
            AdmissionPolicy.refuse(session, Opcodes.Error.TRY_LATER);
        }
    }

    static synchronized void create2(Session session, String name, String family, int players, int size, PartyPolicy policy) {
        if (!session.getChannel().isActive()) return;
        cancelReservation(session);
        // Password work can outlive the creator's admission score.
        if (!policy.admitsTrust(session)) {
            AdmissionPolicy.refuse(session, Opcodes.Error.FILTERED);
            return;
        }

        if (session.getParty() != null || !policy.matches(session.card()) || !AdmissionPolicy.begin(session, Clock.now())) {
            AdmissionPolicy.refuse(session, Opcodes.Error.TRY_LATER);
            return;
        }
        session.setPlayers(players);
        host(session, name, family, size, policy);
    }

    /** FIND selects only public unlocked games. Codes and invitations enter the same decision below. */
    static synchronized void request(Session session, String family, int players, String code, int revision, String password) {
        verifying.remove(session);
        Party party = code.isEmpty() ? parties.values().stream().filter(candidate -> family.equals(candidate.getFamily())
                && !candidate.policy.hidden() && AdmissionPolicy.check(candidate, session, players, false, false) == null)
                .findFirst().orElse(null) : parties.get(code);
        if (party == null || !party.getFamily().equals(family) || !AdmissionPolicy.visible(party, session)) {
            AdmissionPolicy.refuse(session, Opcodes.Error.PARTY_NOT_FOUND);
            return;
        }
        if (session.getParty() != null || !AdmissionPolicy.begin(session, Clock.now())) {
            AdmissionPolicy.refuse(session, Opcodes.Error.TRY_LATER);
            return;
        }
        cancelReservation(session);
        int current = party.revision;
        if (revision != 0 && revision != current) {
            AdmissionPolicy.refuse(session, Opcodes.Error.POLICY_CHANGED);
            return;
        }
        String identity = AdmissionPolicy.identity(session);
        Passwords verifier = party.policy.password();
        if (verifier == null) reserve(session, party, players, current, identity, null, null);
        else {
            Object attempt = new Object();
            verifying.put(session, attempt);
            verifier.verify(session, password, error -> {
                synchronized (PartyController.class) {
                    if (verifying.remove(session, attempt)) reserve(session, party, players, current, identity, error, null);
                }
            });
        }
    }

    /** Recheck ordinary policy, then use the normal reservation and confirmation path. */
    static void invited(Session session, Session inviter, int players) {
        Party party = inviter.getParty();
        if (session.getParty() != null || !AdmissionPolicy.begin(session, Clock.now())) {
            AdmissionPolicy.refuse(session, Opcodes.Error.TRY_LATER);
            return;
        }
        cancelReservation(session);
        String identity = AdmissionPolicy.identity(session);
        if (!available(session, party, players, party.revision, identity)) return;
        com.openrac.net.packets.model.OutgoingPacket game = new com.openrac.net.packets.model.OutgoingPacket(
                com.openrac.net.packets.Packets.INVITE.ordinal(), 4);
        game.append(ListingV2.row(party, session, players, Clock.now()));
        session.send(game);
        reserve(session, party, players, party.revision, identity, null, inviter);
    }

    private static synchronized void reserve(Session session, Party party, int players, int revision, String identity, Opcodes.Error error, Session inviter) {
        if (!session.getChannel().isActive()) return;
        if (error != null) {
            AdmissionPolicy.refuse(session, error);
            return;
        }
        if (!available(session, party, players, revision, identity)) return;
        long token = random.nextLong();
        reservations.put(session, new Reservation(party, players, revision, identity, token, Clock.now() + 20_000, inviter));
        PartyPacket reply = new PartyPacket(Opcodes.Party.RESERVED);
        reply.writeLong(token);
        session.send(reply);
        Log.debug("Reservation session=" + session.getId() + " party=" + party.getCode() + " players=" + players);
    }

    private static boolean available(Session session, Party party, int players, int revision, String identity) {
        if (session.getParty() != null || parties.get(party.getCode()) != party || revision != party.revision
                || !identity.equals(AdmissionPolicy.identity(session))) {
            AdmissionPolicy.refuse(session, Opcodes.Error.POLICY_CHANGED);
            return false;
        }
        ErrorPacket error = AdmissionPolicy.check(party, session, players, true, false);
        // Keep the original detail for the client alone.
        if (error != null) AdmissionPolicy.refuse(session, error);
        return error == null;
    }

    static synchronized void confirm(Session session, long token, long now) {
        Reservation hold = reservations.get(session);
        if (hold == null || hold.until <= now || hold.token != token) {
            if (hold != null && hold.until <= now) reservations.remove(session);
            AdmissionPolicy.refuse(session, Opcodes.Error.RESERVATION_EXPIRED);
            return;
        }
        reservations.remove(session);
        if (hold.inviter != null && !GameInvites.validSource(hold.inviter, session, hold.party)) {
            AdmissionPolicy.refuse(session, Opcodes.Error.PARTY_NOT_FOUND);
            return;
        }
        if (!available(session, hold.party, hold.players, hold.revision, hold.identity)) return;
        session.setPlayers(hold.players);
        add(session, hold.party);
    }

    private static long statsAt; // Clock.now() of the last statistics lines, under the lock.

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
        if (session.getParty() != null) {
            session.send(new ErrorPacket(Opcodes.Error.ALREADY_IN_PARTY));
            return;
        }

        session.setPlayers(players);
        host(session, description, family, size, null);
    }

    /**
     * Adds the session to the party with the code, telling the members first.
     * @param session The session joining.
     * @param code The join code it entered.
     * @param family The session's game family, null when its client named none.
     * @param players The game slots the session's console fills.
     */

    public static synchronized void join(Session session, String code, String family, int players) {
        // A session belongs to one party at a time.
        if (session.getParty() != null) {
            session.send(new ErrorPacket(Opcodes.Error.ALREADY_IN_PARTY));
            return;
        }

        // Players type the code, so case does not matter.
        Party party = parties.get(code.toUpperCase(Locale.ROOT));

        // A mistyped code, or a party whose host left.
        if (party == null) {
            session.send(new ErrorPacket(Opcodes.Error.PARTY_NOT_FOUND));
            return;
        }

        // Another game's party cannot be played; familyless clients cannot read why.
        if (!party.getFamily().equals(family == null ? Constants.DEFAULT_FAMILY : family)) {
            session.send(family == null ? new ErrorPacket(Opcodes.Error.PARTY_NOT_FOUND) : new ErrorPacket(Opcodes.Error.OTHER_GAME, party.getFamily()));
            return;
        }

        session.setPlayers(players);

        ErrorPacket refusal = party.check(session);

        // Waiting for its host, running, built differently or full.
        if (refusal != null) {
            AdmissionPolicy.refuse(session, refusal);
            return;
        }

        add(session, party);
    }

    /**
     * Places the session in the oldest party with room, or makes it the host of a new party when
     * there is none.
     * @param session The session looking for a match.
     * @param family The session's game family.
     * @param players The game slots the session's console fills.
     */

    public static synchronized void find(Session session, String family, int players) {
        // A session belongs to one party at a time.
        if (session.getParty() != null) {
            session.send(new ErrorPacket(Opcodes.Error.ALREADY_IN_PARTY));
            return;
        }

        session.setPlayers(players);

        for (Party party : parties.values()) {
            // Only a party of the finder's own game can take it.
            if (!party.getFamily().equals(family)) continue;

            // Waiting for its host, running, built differently or full.
            if (party.check(session) != null) continue;

            // Hidden games never participate in automatic matching.
            if (party.policy.hidden() || party.wasKicked(session)) continue;

            add(session, party);
            return;
        }

        // No party has room, so the finder hosts the next one.
        host(session, "", family, 0, null);
    }

    /**
     * Sends the session the parties it could join: oldest first, with room, of its game, not its own.
     * @param session The session asking.
     * @param family The session's game family.
     * @param withAdverts Whether each listing ends with its host's advert.
     */

    public static synchronized void list(Session session, String family, boolean withAdverts) {
        OutputBuffer listing = new OutputBuffer();
        int count = 0;

        for (Party party : parties.values()) {
            // Another game's party could not be played.
            if (!party.getFamily().equals(family)) continue;

            // A session has no use for the party it is already in.
            if (party == session.getParty() || party.policy.hidden()) continue;

            // The list is for joining, and this one would refuse the asker.
            if (party.check(session) != null) continue;

            // The count is one byte, so the list is cut off here.
            if (count == Constants.MAX_LISTED_PARTIES) break;

            // Only clients that asked for adverts can read past the description.
            listing.append(withAdverts ? party.serializeListingWithAdvert() : party.serializeListing());
            count++;
        }

        OutputBuffer payload = new OutputBuffer();

        payload.writeUnsignedByte(count);
        payload.append(listing);

        session.send(new PartyPacket(Opcodes.Party.LIST, payload));
    }

    /**
     * Tells the members that read slots which slot each member holds.
     * @param party The party whose membership changed.
     */

    private static void sendSlots(Party party) {
        sendSlots(party, null);
    }

    /**
     * Tells the members that read slots which slot each member holds, but one.
     * @param party The party whose membership changed.
     * @param skipped A member that already has them, or null.
     */

    private static void sendSlots(Party party, Session skipped) {
        PartyPacket packet = new PartyPacket(Opcodes.Party.SLOTS, party.serializeSlots());

        // Shipped clients close on an unknown opcode.
        for (Session member : party.getMembers())
            if (member.canReadSlots() && member != skipped) member.send(packet);
    }

    /**
     * Sets the bytes the host's party is listed with.
     * @param session The session asking.
     * @param advert The bytes, at most the advert limit.
     */

    public static synchronized void advert(Session session, byte[] advert) {
        Party party = session.getParty();

        // Only a party has a listing to describe.
        if (party == null) {
            session.send(new ErrorPacket(Opcodes.Error.NOT_IN_PARTY));
            return;
        }

        // The host speaks for its party.
        if (!party.isHost(session)) {
            session.send(new ErrorPacket(Opcodes.Error.NOT_HOST));
            return;
        }

        party.setAdvert(advert);
    }

    /**
     * Makes the session the host of a new party and sends it the party's details.
     * @param session The session hosting.
     * @param description The sanitised description to list it under.
     * @param family The session's game family, which the party keeps.
     * @param asked The game slots the host asks for, 0 for its family's.
     */

    private static void host(Session session, String description, String family, int asked, PartyPolicy policy) {
        // CREATE and the hosting branch of FIND share this gate.
        String address = Admin.address(session.getChannel().remoteAddress());
        String key = AdmissionPolicy.identity(session);
        if (!RegionAdmin.canHost() || !AdmissionPolicy.admitted(session)
                || parties.values().stream().anyMatch(p -> p.isCreatedBy(key))
                || !address.isEmpty() && parties.values().stream().filter(p -> p.creatorAddress.equals(address)).count() >= Constants.MAX_GAMES_PER_IP) {
            AdmissionPolicy.refuse(session, Opcodes.Error.TRY_LATER);
            return;
        }

        int size = Constants.getPartySize(family);

        // A host may ask for fewer slots than its family, never more.
        if (asked > 0) size = Math.min(size, asked);

        // Nor more than its own game shows.
        if (session.getWidth() > 0) size = Math.min(size, session.getWidth());

        if (session.getPlayers() > size && (policy != null || family.equals("rac3-60-1"))) {
            AdmissionPolicy.refuse(session, Opcodes.Error.PARTY_FULL);
            return;
        }
        Party party = new Party(generateCode(), session, description, family, Math.max(size, session.getPlayers()));
        if (policy != null) {
            party.versioned = true;
            party.extendedPolicy = session.adminProtocol();
            party.policy = policy;
            if (policy.removeIdle()) party.useIdleRule();
        }
        cancelReservation(session);

        parties.put(party.getCode(), party);
        Telemetry.event(Admin.Kind.ROOM, session, party, "CREATED", 0);
        LobbyRooms.leave(session);
        session.setParty(party);

        Log.info(describe(session) + " is hosting party " + party.getCode() + " (" + family + ", " + party.getSize() + " slots, " + describeClient(session) + ").");

        session.send(new PartyPacket(Opcodes.Party.INFO, party.serialize()));
        sendSlots(party);
        party.publishRoster();
    }

    /**
     * Adds the session to a party with room. The newcomer has its member list and slots before
     * any member's frame reaches it, and before the others hear of it, so nothing it receives
     * comes from a member it does not know.
     * @param session The session joining.
     * @param party The party it joins.
     */

    private static void add(Session session, Party party) {
        cancelReservation(session);
        party.add(session);
        LobbyRooms.leave(session);
        session.setParty(party);

        session.send(new PartyPacket(Opcodes.Party.INFO, party.serialize()));

        // Shipped clients close on an unknown opcode.
        if (session.canReadSlots()) session.send(new PartyPacket(Opcodes.Party.SLOTS, party.serializeSlots()));

        party.admit(session);
        Reports.event(party.getMembers(), Opcodes.Party.JOINED, session.getId(), party.getSlot(session));

        PartyPacket joined = new PartyPacket(Opcodes.Party.JOINED, party.serializeJoined(session, false));
        PartyPacket joinedWithSlot = new PartyPacket(Opcodes.Party.JOINED, party.serializeJoined(session, true));

        for (Session member : party.getMembers()) {
            // The newcomer knows it joined.
            if (member == session) continue;

            // Slot readers take the newcomer's slot with its name.
            member.send(member.canReadSlots() ? joinedWithSlot : joined);
        }

        sendSlots(party, session);
        party.publishRoster();

        Log.info(describe(session) + " joined party " + party.getCode() + " in slot " + party.getSlot(session) + " (" + party.getPlayers() + "/"
                + party.getSize() + " players, " + describeClient(session) + ").");
    }

    /**
     * Check a legacy host kick against the same hierarchy as an ACTION request.
     * A managed region waits for the API to audit it before removing the member.
     * @param session The session asking.
     * @param target The id of the member to remove.
     */

    public static synchronized void kick(Session session, int target) {
        Party party = session.getParty();

        if (party == null) {
            session.send(new ErrorPacket(Opcodes.Error.NOT_IN_PARTY));
            return;
        }

        for (Session member : party.getMembers()) {
            if (member.getId() != target) continue;
            // v1 treats a host selecting its own row as a silent no-op.
            if (!AdminService.kick(session, member) && member != session) session.send(new ErrorPacket(Opcodes.Error.NOT_HOST));
            return;
        }

        // Likely left a moment ago: nothing to do or tell the host.
    }

    /** Operational reasons never include player or operator free text. */

    public enum KickReason {
        HOST, HOST_IDLE, HOST_AWAY, MODERATOR, PANEL, INTEGRITY_MISMATCH, INTEGRITY_MISSING
    }

    /**
     * Removes a member through ordinary leave and host election.
     * @param member Console to remove.
     * @param reason Validated source of the decision.
     */

    public static synchronized void eject(Session member, KickReason reason) {
        Party party = member.getParty();
        if (party == null) return;
        Log.info("Kick party=" + party.getCode() + " session=" + member.getId() + " slot=" + party.getSlot(member) + " reason=" + reason + ".");
        if (reason == KickReason.HOST) party.hostAction(party.getHost(), Clock.now());
        party.markKicked(member);
        member.send(new PartyPacket(Opcodes.Party.KICKED));
        leave(member, Opcodes.Participation.KICKED);
    }

    /**
     * Takes the session out of its party. The party ends when its host leaves.
     * @param session The session leaving.
     * @return False when the session was not in a party.
     */

    public static synchronized boolean leave(Session session) {
        return leave(session, session.isAway() ? Opcodes.Participation.AWAY : Opcodes.Participation.LEFT);
    }

    private static boolean leave(Session session, Opcodes.Participation reason) {
        Party party = session.getParty();

        // Disconnects call this for sessions in no party too.
        if (party == null) return cancelReservation(session);

        party.remove(session, reason);
        party.forgetCreator(session);
        session.setParty(null);
        LobbyRooms.enter(session);

        Log.info(describe(session) + " left party " + party.getCode() + " reason=" + reason + ".");

        // The party goes on under the next host, or has ended.
        if (party.isHost(session) && !takeOver(party)) return true;

        party.broadcast(new PartyPacket(Opcodes.Party.LEFT, session.getId()));
        sendSlots(party);
        party.publishRoster();

        return true;
    }

    /**
     * A connection dropped. A client that comes back keeps its slot, and the others are told; any
     * other leaves as it always did.
     * @param session The session whose connection went.
     * @param now The time of the drop, as Clock.now().
     */

    public static synchronized void dropped(Session session, long now) {
        cancelReservation(session);
        boolean lobby = session.reconnects() && !LobbyRooms.members(session).isEmpty();
        LobbyRooms.leave(session);
        Party party = session.getParty();
        if (party == null && lobby) {
            session.markAway(now);
            awayLobby.put(session.getId(), session);
            if (awayLobby.size() > 2048) awayLobby.pollFirstEntry();
            return;
        }

        // In no party, or one with no way back.
        if (party == null || !session.resumes()) {
            leave(session, Opcodes.Participation.AWAY);
            return;
        }

        party.away(session, now);
        session.markAway(now);
        party.broadcast(new PartyPacket(session.getId(), false));

        Log.info(describe(session) + " dropped out of party " + party.getCode() + "; its slot waits.");
    }

    /**
     * The next host takes over, or, with nobody who can, the party ends.
     * @param party A party whose host is gone or declined.
     * @return Whether the party goes on.
     */

    private static boolean takeOver(Party party) {
        Session next = party.nextHost();

        if (next != null) {
            int epoch = party.changeHost(next);
            Telemetry.event(Admin.Kind.HOST_MIGRATION, next, party, "SUCCESSOR", 0);

            Reports.event(party.getMembers(), Opcodes.Party.HOST_CHANGED, next.getId(), epoch);
            party.broadcast(new PartyPacket(next.getId(), epoch));
            party.publishRoster();

            Log.info(describe(next) + " took over party " + party.getCode() + " in slot " + party.getSlot(next) + " (epoch " + epoch + ").");
            return true;
        }

        if (party.getState() == MatchState.STARTED && !party.getMembers().isEmpty())
            Telemetry.event(Admin.Kind.OFFLINE_CONVERSION, party.getHost(), party, "NO_SUCCESSOR", 0);

        Telemetry.event(Admin.Kind.ROOM, party.getHost(), party, "ENDED", 0);
        party.finish();
        parties.remove(party.getCode());

        // Without a host there is no game left to link to.
        for (Session member : party.getMembers()) member.setParty(null);

        party.broadcast(new PartyPacket(Opcodes.Party.END));
        for (Session member : party.getMembers()) LobbyRooms.enter(member);

        Log.info("Party " + party.getCode() + " ended: nobody could host it.");
        return false;
    }

    /**
     * The host's word on who follows it, or a new host saying it cannot.
     * @param session The session asking.
     * @param decline Whether it declines.
     * @param ids The ones that may follow, the first choice first.
     */

    public static synchronized void successors(Session session, boolean decline, List<Integer> ids) {
        Party party = session.getParty();

        if (party == null) {
            session.send(new ErrorPacket(Opcodes.Error.NOT_IN_PARTY));
            return;
        }

        // Only the host has the say.
        if (!party.isHost(session)) {
            session.send(new ErrorPacket(Opcodes.Error.NOT_HOST));
            return;
        }

        if (!decline) {
            party.setSuccessors(ids);
            return;
        }

        party.decline(session);
        takeOver(party);
    }

    /**
     * The host's word on its match: staging, or started and whether newcomers may still join.
     * @param session The session asking.
     * @param state The match's state.
     * @param admitsJoins Whether a started match takes newcomers.
     */

    public static synchronized void state(Session session, MatchState state, boolean admitsJoins) {
        Party party = session.getParty();

        // Only a party member has a match to report.
        if (party == null) {
            session.send(new ErrorPacket(Opcodes.Error.NOT_IN_PARTY));
            return;
        }

        // Only the host has the say.
        if (!party.isHost(session)) {
            session.send(new ErrorPacket(Opcodes.Error.NOT_HOST));
            return;
        }

        boolean changed = party.getState() != state;

        // A repeated state changes nothing worth a line.
        if (changed)
            Log.info("Party " + party.getCode() + " is " + state.name().toLowerCase(Locale.ROOT) + (admitsJoins ? ", taking newcomers." : "."));

        if (changed) {
            Telemetry.event(Admin.Kind.ROOM, session, party, state.name(), 0);
            Reports.event(party.getMembers(), Opcodes.Party.STATE, session.getId(), state.ordinal());
        }

        party.setState(state, admitsJoins);
        if (changed) AdminService.roster(party.getMembers());

        // Issue the initial ballot before the next sweep.
        if (changed && state == MatchState.STARTED) checkData(party, Clock.now());
    }

    /**
     * A completed map load shortens the initial reply deadline.
     * @param session Client finishing a load.
     * @param now Monotonic milliseconds.
     */

    public static synchronized void ready(Session session, long now) {
        Party party = session.getParty();

        // A menu load can finish after leaving the party.
        if (party == null) return;

        synchronized (party) {
            party.ready(session, now);
            // Only a party with a live vote waits on map loads.
            if (party.integrity != null) party.integrity.ready(session, now);
        }
    }

    /**
     * Takes a console's digest answer and resolves the vote if it is complete.
     * @param session Console answering on its own connection.
     * @param match Server match generation.
     * @param round Challenge number.
     * @param pair Shared and regional digests.
     * @param now Monotonic milliseconds.
     */

    public static synchronized void answer(Session session, int match, int round, byte[] pair, long now) {
        Party party = session.getParty();

        // A reply may cross a room closure.
        if (party == null) return;

        synchronized (party) {
            // Stale, duplicate or unexpected answers are logged and ignored.
            if (party.integrity == null || !party.integrity.answer(session, match, round, pair, now)) {
                Log.warning("Integrity drop session=" + session.getId() + " match=" + match + " round=" + round + ".");
                return;
            }

            party.ready(session, now);
            Log.info("Integrity reply session=" + session.getId() + " slot=" + party.getSlot(session) + " match=" + match + " round=" + round + ".");
            checkData(party, now);
        }
    }

    /**
     * Resolves a whole ballot before removing anybody. A bad host ends the match without election.
     * @param party The party whose vote may be complete.
     * @param now Monotonic milliseconds.
     */

    static synchronized void checkData(Party party, long now) {
        // Relay and FINAL handlers also retire ballots under this lock.
        synchronized (party) {
            // No match is running a vote.
            if (party.integrity == null) return;

            IntegrityRound.Result result = party.integrity.poll(party, now);

            // The vote is still open.
            if (result == null) return;

            Session host = party.getHost();
            boolean badHost = result.mismatched().contains(host);
            ErrorPacket required = new ErrorPacket(Opcodes.Error.GAME_DATA, Constants.CHECK_REQUIRED);
            ErrorPacket error = new ErrorPacket(Opcodes.Error.GAME_DATA, "Your game data does not match.");

            // A tie or an unreliable host ends the match without election.
            if (result.tie() || badHost || result.skipped().contains(host)) {
                ErrorPacket mismatch = new ErrorPacket(Opcodes.Error.GAME_DATA, "Game data does not match.");
                for (Session member : party.getMembers()) {
                    // Missing a required check never implies a mismatched digest.
                    if (result.skipped().contains(member)) member.send(required);
                    else if (result.tie() || badHost) member.send(mismatch);
                    else if (result.mismatched().contains(member)) member.send(error);
                }
                if (badHost) ModerationStore.local.flagHost(host);
                Log.warning("Integrity end party=" + party.getCode() + " host=" + host.getId() + ".");
                party.finish();
                parties.remove(party.getCode());
                for (Session member : party.getMembers()) member.setParty(null);
                party.broadcast(new PartyPacket(Opcodes.Party.END));
                for (Session member : party.getMembers()) LobbyRooms.enter(member);
                return;
            }

            for (Session member : party.getMembers()) {
                if (result.skipped().contains(member)) {
                    member.send(required);
                    eject(member, KickReason.INTEGRITY_MISSING);
                } else if (result.mismatched().contains(member)) {
                    member.send(error);
                    eject(member, KickReason.INTEGRITY_MISMATCH);
                }
            }
            party.integrity.release();
        }
    }

    /** Verify both TLS offers and the token before moving any identity or slot. */
    private static Session reconnect(Session fresh, String code, Party party, int id, long token) {
        Session held = code.isEmpty() ? awayLobby.get(id) : party == null ? null
                : party.getMembers().stream().filter(s -> s.getId() == id).findFirst().orElse(null);
        if (code.isEmpty() && held == null) held = SessionRegistry.get(id);
        if (held == null || fresh == held || !held.reconnects() || held.getParty() != party || fresh.getParty() != null
                || !AdmissionPolicy.secure(fresh) || !held.canChat() || held.card() == null || !fresh.canReadSlots()
                || fresh.getProtocol() != held.getProtocol() || fresh.getWidth() != held.getWidth()
                || fresh.extensions() != held.extensions() || fresh.checksData() != held.checksData()
                || !MessageDigest.isEqual(ByteBuffer.allocate(8).putLong(token).array(), ByteBuffer.allocate(8).putLong(held.getResumeToken()).array())
                || held.isAway() && Clock.now() - held.getAwayAt() >= Constants.RESUME_SECONDS * 1000L
                || SessionRegistry.replaced(held) || !AdmissionPolicy.admitted(held)
                || Sanctions.refused(fresh.getChannel(), fresh.adminProtocol(), held.getAccountId(),
                        held.getPlayerKey(), held.getInstallId(), held.getName(), false)
                || party != null && AdmissionPolicy.check(party, held, held.getPlayers(), true, true, party.creator() == id) != null) return null;
        awayLobby.remove(id);
        cancelReservation(fresh);
        LobbyRooms.leave(held);
        SessionRegistry.remove(fresh);
        Channel stale = held.rebind(fresh.getChannel());
        held.refreshLimits();
        SessionRegistry.add(held);
        stale.close();

        held.greet();
        UdpPacket offer = new UdpPacket(held.getToken(), Constants.PORT, Constants.FEATURES, held.getResumeToken());
        offer.writeString(com.openrac.server.discovery.Status.settings().policy());
        offer.writeUnsignedByte(NetworkConstants.OFFER_CHAT | NetworkConstants.OFFER_FILTERS | held.social.offer(held) | held.quickOffer()
                | ((held.extensions() & NetworkConstants.EXT_NOTICES) != 0 ? NetworkConstants.OFFER_NOTICES : 0));
        held.send(offer);
        SecureDatagram.offer(held);
        if (party == null) LobbyRooms.enter(held);
        else {
            held.send(new PartyPacket(Opcodes.Party.INFO, party.serialize()));
            sendSlots(party);
            party.resumed(held);
            party.publishRoster();
            for (Session member : party.getMembers()) if (member != held) member.send(new PartyPacket(id, true));
        }
        return held;
    }

    /**
     * Takes a session back: the connection that proved it moves onto the old session, which keeps
     * its id, its party and its slot. The session the new connection made for itself is dropped.
     * @param fresh The session of the connection asking.
     * @param code The party's join code.
     * @param id The id of the session to take back.
     * @param token That session's resume token.
     * @return The session taken back, or null when it was refused.
     */

    public static synchronized Session resume(Session fresh, String code, int id, long token) {
        Party party = parties.get(code);
        if (fresh.reconnects() && fresh.card() == null && fresh.getInstallId().isEmpty() && fresh.getAccountId() == 0)
            return reconnect(fresh, code, party, id, token);
        if (!AdmissionPolicy.admitted(fresh)) return null;

        // A new connection is in no party; the party may be gone.
        if (fresh.getParty() != null || party == null) return null;

        Session held = null;

        for (Session member : party.getMembers()) if (member.getId() == id) held = member;

        // Compared whole: only the token keeps a stranger out of the slot.
        byte[] asked = ByteBuffer.allocate(Long.BYTES).putLong(token).array();

        if (held == null || !MessageDigest.isEqual(asked, ByteBuffer.allocate(Long.BYTES).putLong(held.getResumeToken()).array())) return null;

        if (held.reconnects() && !fresh.reconnects()) return null;
        // Held slots retain the original account and player key.
        if (Sanctions.refused(fresh.getChannel(), fresh.adminProtocol(), held.getAccountId(),
                held.getPlayerKey(), held.getInstallId(), held.getName(), false)) return null;
        if (held.getAccountId() != fresh.getAccountId() || !held.getPlayerKey().equals(fresh.getPlayerKey())
                || !held.getInstallId().equals(fresh.getInstallId()) || held.filters() && !fresh.filters()
                || held.isAway() && Clock.now() - held.getAwayAt() >= Constants.RESUME_SECONDS * 1000L
                || AdmissionPolicy.check(party, fresh, held.getPlayers(), true, true, party.creator() == held.getId()) != null) return null;
        cancelReservation(fresh);
        held.unlocked = fresh.unlocked;
        if (fresh.filters() || party.policy.restrictsCard()) held.setCard(fresh.card());

        // Back before the drop was noticed, so the old connection is stale.
        Channel stale = held.rebind(fresh.getChannel());
        held.refreshLimits();

        stale.close();

        LobbyRooms.leave(fresh);
        SessionRegistry.remove(fresh);
        SessionRegistry.add(held);

        // The connection now knows this session by its old id.
        held.setExtensions(fresh.extensions());
        held.greet();
        UdpPacket offer = new UdpPacket(held.getToken(), Constants.PORT, Constants.FEATURES, held.getResumeToken());
        // Chat is offered only when both connections can chat.
        if (fresh.canChat() && held.canChat()) offer.writeUnsignedByte(NetworkConstants.OFFER_CHAT | held.quickOffer() | (fresh.filters() ? NetworkConstants.OFFER_FILTERS : 0));
        else held.setCard(null);
        held.send(offer);

        // Datagrams resume only for the same player on the same install.
        if (fresh.canChat() && held.canChat() && fresh.getPlayerKey().equals(held.getPlayerKey())
                && fresh.getInstallId().equals(held.getInstallId())) SecureDatagram.offer(held);
        held.send(new PartyPacket(Opcodes.Party.INFO, party.serialize()));
        sendSlots(party);
        party.resumed(held);
        party.publishRoster();

        for (Session member : party.getMembers()) if (member != held) member.send(new PartyPacket(held.getId(), true));

        Log.info(describe(held) + " came back to party " + party.getCode() + ".");

        return held;
    }

    /**
     * Once a second: closes clients gone quiet, and gives up on slots whose time is out.
     * @param now The time, as Clock.now().
     */

    public static synchronized void sweep(long now) {
        reservations.entrySet().removeIf(entry -> {
            Reservation hold = entry.getValue();
            if (now < hold.until && parties.get(hold.party.getCode()) == hold.party) return false;
            Log.info("Reservation expired session=" + entry.getKey().getId() + " party=" + hold.party.getCode());
            return true;
        });
        awayLobby.values().removeIf(s -> now - s.getAwayAt() >= Constants.RESUME_SECONDS * 1000L);
        LobbyRooms.sweep(now);
        GameInvites.expire(now);
        for (Session session : SessionRegistry.members()) session.reports.expire(now);
        // Statistics go out every few seconds, not every sweep.
        if (now - statsAt >= Constants.STATS_LOG_SECONDS * 1000L) {
            statsAt = now;

            for (Party party : parties.values()) logStats(party);
        }

        for (Party party : new ArrayList<>(parties.values())) {
            checkData(party, now);

            // The vote may have ended this party.
            if (!parties.containsKey(party.getCode())) continue;

            // A host that stays gone keeps its slot, like any member.
            if (party.isWaiting()) {
                boolean empty = party.getMembers().stream().allMatch(Session::isAway);
                long deadline = empty ? 120_000L : Constants.HOST_GRACE_SECONDS * 1000L;
                if (now - party.getHost().getAwayAt() >= deadline && !takeOver(party)) continue;
            }

            long tick = System.nanoTime();
            if (party.unstableHost(tick) && party.nextHost() != null) takeOver(party);
            for (Session member : party.getMembers()) {
                if (!party.removeIdle(member, tick) || AdminService.role(member).rank() >= com.openrac.net.packets.model.Roles.MODERATOR.rank()) continue;
                com.openrac.server.moderation.Sanctions.notice(member, 0, "Game rules", "No input for 2 minutes.", Long.MAX_VALUE, true);
                eject(member, KickReason.HOST_IDLE);
            }
            if (!parties.containsKey(party.getCode())) continue;

            for (Session member : party.getMembers()) {
                // A client loading a map said it would be silent this long.
                if (!member.isAway() && member.isLoading(now)) continue;

                // Only resuming clients keep talking while they stand still.
                if (member.resumes() && !member.isAway() && now - member.getHeardAt() >= Constants.PARTY_IDLE_SECONDS * 1000L) {
                    member.metrics.disconnect = "PARTY_IDLE";
                    Log.info(describe(member) + " went quiet.");
                    member.close();
                }

                // A client that promised TIME and sends nothing has hung or died.
                if (!member.resumes() && member.hasKeepAlive() && now - member.getHeardAt() >= Constants.KEEP_ALIVE_IDLE_SECONDS * 1000L) {
                    member.metrics.disconnect = "KEEP_ALIVE_TIMEOUT";
                    Telemetry.event(Admin.Kind.CRASH, member, party, "SUSPECTED_HANG", 0);
                    Log.info(describe(member) + " stopped sending, dropping it.");
                    member.close();
                }

                // The party waits on a host's slot until the grace ends.
                if (member.isAway() && !party.isHost(member) && now - member.getAwayAt() >= Constants.RESUME_SECONDS * 1000L) leave(member);
            }

        }
    }

    /**
     * Logs what a party relayed since its last line, then each member that lost frames.
     * @param party The party.
     */

    private static void logStats(Party party) {
        RelayStats.Counts total = null;
        List<String> lossy = new ArrayList<>();

        for (Session member : party.getMembers()) {
            RelayStats.Counts counts = member.getStats().take();

            // The first member's counts start the total.
            total = total == null ? counts : total.plus(counts);

            // Members that lost nothing need no line of their own.
            if (counts.getDropped() > 0) lossy.add(describe(member) + " in party " + party.getCode() + ": " + counts.describe() + ".");
        }

        // A quiet party has nothing to report.
        if (total == null || total.isEmpty()) return;

        Log.info("Party " + party.getCode() + " (" + party.getFamily() + ", " + party.getState().name().toLowerCase(Locale.ROOT) + ", "
                + party.getMembers().size() + " members, " + party.getPlayers() + " players): " + total.describe() + ".");

        for (String line : lossy) Log.info(line);
    }

    /**
     * Describes the client for log lines.
     * @param session A session.
     * @return What the client said it plays, as log lines name it.
     */

    private static String describeClient(Session session) {
        // Older clients send no build.
        return "protocol " + session.getProtocol() + ", " + session.getRegion() + ", build " + (session.getBuild().isEmpty() ? "unknown" : session.getBuild());
    }

    /**
     * @param session A session.
     * @return The session's id and name, as log lines name it.
     */

    private static String describe(Session session) {
        return "Session " + session.getId() + " (" + session.getName() + ")";
    }

    /**
     * Picks a join code no open party uses.
     * @return The new code.
     */

    private static String generateCode() {
        StringBuilder code = new StringBuilder(Constants.CODE_LENGTH);

        // Draw again on the rare clash with an open party.
        while (code.isEmpty() || parties.containsKey(code.toString())) {
            code.setLength(0);

            for (int i = 0; i < Constants.CODE_LENGTH; i++)
                code.append(Constants.CODE_ALPHABET.charAt(random.nextInt(Constants.CODE_ALPHABET.length())));
        }

        return code.toString();
    }

    /**
     * @param code A join code.
     * @return Whether an open party uses the code.
     */

    public static synchronized boolean exists(String code) {
        return parties.containsKey(code);
    }

    /** @return Parties in creation order, including those awaiting resume. */

    public static synchronized List<Party> parties() {
        return List.copyOf(parties.values());
    }

    /**
     * @param command Hub action for an exact session within one party.
     * @return Acknowledgement after mutation under the membership lock.
     */

    public static synchronized String moderate(Admin.Command command) {
        Party party = parties.get(command.room());
        if (party == null) return "ROOM_NOT_FOUND";

        if (command.action() == Admin.Action.CLOSE) {
            party.finish();
            parties.remove(party.getCode());
            Telemetry.event(Admin.Kind.ROOM, party.getHost(), party, "CLOSED", 0);
            party.broadcast(new PartyPacket(Opcodes.Party.END));
            for (Session member : party.getMembers()) {
                member.setParty(null);
                LobbyRooms.enter(member);
            }
            return "OK";
        }
        for (Session member : party.getMembers()) {
            if (member.getId() != command.session()) continue;

            // Administrative kicks can also remove the host.
            eject(member, KickReason.PANEL);
            return "OK";
        }
        return "MEMBER_NOT_FOUND";
    }

    /**
     * @return How many parties are open.
     */

    public static synchronized int getCount() {
        return parties.size();
    }
}
