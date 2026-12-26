package com.openrac.server.controllers;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.net.packets.values.Participation;
import com.openrac.common.utils.Clock;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.game.party.AdmissionStage;
import com.openrac.server.game.party.KickReason;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.party.PartySerializer;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.PartyConstants;

import java.util.Locale;

/**
 * Moves players in and out of parties. Every change holds the membership lock, the monitor of
 * {@link PartyController}; methods without a lock of their own are called with it held.
 */

public class MembershipController {
    /**
     * Adds the session to the party with the code, telling the members first.
     * @param session The session joining.
     * @param code The join code it entered.
     * @param family The session's game family, null when its client named none.
     * @param players The game slots the session's console fills.
     */

    public static void join(Session session, String code, String family, int players) {
        synchronized (PartyController.class) {
            // A session belongs to one party at a time.
            if (PartyController.refuseMember(session)) return;

            // Players type the code, so case does not matter.
            Party party = PartyController.get(code.toUpperCase(Locale.ROOT));

            // A mistyped code, or a party whose host left.
            if (party == null) {
                session.send(new ErrorPacket(Opcodes.Error.PARTY_NOT_FOUND));
                return;
            }

            // Another game's party cannot be played; familyless clients cannot read why.
            if (!party.getFamily().equals(family == null ? PartyConstants.DEFAULT_FAMILY : family)) {
                session.send(family == null ? new ErrorPacket(Opcodes.Error.PARTY_NOT_FOUND) : new ErrorPacket(Opcodes.Error.OTHER_GAME, party.getFamily()));
                return;
            }

            session.getClient().setPlayers(players);

            ErrorPacket refusal = AdmissionRules.check(party, session, players, AdmissionStage.ASKING);

            // Waiting for its host, running, built differently or full.
            if (refusal != null) {
                AdmissionController.refuse(session, refusal);
                return;
            }

            add(session, party);
        }
    }

    /**
     * Places the session in the oldest party with room, or makes it the host of a new party when
     * there is none.
     * @param session The session looking for a match.
     * @param family The session's game family.
     * @param players The game slots the session's console fills.
     */

    public static void find(Session session, String family, int players) {
        synchronized (PartyController.class) {
            // A session belongs to one party at a time.
            if (PartyController.refuseMember(session)) return;

            session.getClient().setPlayers(players);

            for (Party party : PartyController.getParties()) {
                // Only a party of the finder's own game can take it.
                if (!party.getFamily().equals(family)) continue;

                // Nobody waits for a download it did not ask for.
                if (party.getSettings().getMap().isCustom()) continue;

                // Waiting for its host, running, built differently or full.
                if (AdmissionRules.check(party, session, players, AdmissionStage.ASKING) != null) continue;

                // Hidden games never participate in automatic matching.
                if (party.getSettings().getPolicy().isHidden() || party.getSanctions().isKicked(session)) continue;

                add(session, party);
                return;
            }

            // No party has room, so the finder hosts the next one.
            PartyController.open(session, "", family, 0, null);
        }
    }

    /**
     * Adds the session to a party with room. The newcomer has its member list and slots before
     * any member's frame reaches it, and before the others hear of it, so nothing it receives
     * comes from a member it does not know.
     * @param session The session joining.
     * @param party The party it joins.
     */

    static void add(Session session, Party party) {
        ReservationController.cancel(session);
        BotController.makeRoom(session, party);
        party.add(session);
        LobbyController.leave(session);
        session.setParty(party);

        // The room's map must be on offer before the room names it.
        MapController.refresh(session);
        session.send(new PartyPacket(Opcodes.Party.INFO, PartySerializer.serializeInfo(party)));
        MapController.describe(session, party);

        // Shipped clients close on an unknown opcode.
        if (session.getClient().canReadSlots()) session.send(new PartyPacket(Opcodes.Party.SLOTS, PartySerializer.serializeSlots(party)));

        party.admit(session);
        EvidenceController.logEvent(party.getMembers(), Opcodes.Party.JOINED, session.getId(), party.getSlot(session));

        PartyPacket joined = new PartyPacket(Opcodes.Party.JOINED, PartySerializer.serializeJoined(party, session, false));
        PartyPacket joinedWithSlot = new PartyPacket(Opcodes.Party.JOINED, PartySerializer.serializeJoined(party, session, true));

        for (Session member : party.getMembers()) {
            // The newcomer knows it joined.
            if (member == session) continue;

            // Slot readers take the newcomer's slot with its name.
            member.send(member.getClient().canReadSlots() ? joinedWithSlot : joined);
        }

        sendSlots(party, session);
        party.publishRoster();

        Log.info(SessionController.describe(session) + " joined party " + party.getCode() + " in slot " + party.getSlot(session) + " (" + party.getPlayers() + "/"
                + party.getSize() + " players, " + session.getClient().getLabel() + ").");
    }

    /**
     * Tells the members that read slots which slot each member holds, but one.
     * @param party The party whose membership changed.
     * @param skipped A member that already has them, or null.
     */

    static void sendSlots(Party party, Session skipped) {
        PartyPacket packet = new PartyPacket(Opcodes.Party.SLOTS, PartySerializer.serializeSlots(party));

        // Shipped clients close on an unknown opcode.
        for (Session member : party.getMembers()) if (member.getClient().canReadSlots() && member != skipped) member.send(packet);
    }

    /**
     * Takes the session out of its party. The party ends when its host leaves and nobody follows.
     * @param session The session leaving.
     * @return False when the session was not in a party.
     */

    public static boolean leave(Session session) {
        synchronized (PartyController.class) {
            return leave(session, session.isAway() ? Participation.AWAY : Participation.LEFT);
        }
    }

    /**
     * Takes the session out of its party for a given reason.
     * @param session The session leaving.
     * @param reason How it left.
     * @return False when the session was in no party and held no seat.
     */

    static boolean leave(Session session, Participation reason) {
        Party party = session.getParty();

        // Disconnects call this for sessions in no party too.
        if (party == null) return ReservationController.cancel(session);

        BotController.release(session, party);
        party.remove(session, reason);
        party.getCreator().forget(session);
        party.getSettings().getMap().forget(session);
        session.setParty(null);
        LobbyController.enter(session);

        Log.info(SessionController.describe(session) + " left party " + party.getCode() + " reason=" + reason + ".");

        // The party goes on under the next host, or has ended.
        if (party.isHost(session) && !HostController.takeOver(party)) return true;

        party.broadcast(new PartyPacket(Opcodes.Party.LEFT, session.getId()));
        sendSlots(party, null);
        party.publishRoster();

        return true;
    }

    /**
     * Checks an older client's kick against the same hierarchy as an ACTION request. A managed
     * region waits for the API to audit it before removing the member.
     * @param session The session asking.
     * @param target The id of the member to remove.
     */

    public static void kick(Session session, int target) {
        synchronized (PartyController.class) {
            Party party = session.getParty();

            // Only a member can remove another.
            if (party == null) {
                session.send(new ErrorPacket(Opcodes.Error.NOT_IN_PARTY));
                return;
            }

            for (Session member : party.getMembers()) {
                // A member that just left is nothing to act on or report.
                if (member.getId() != target) continue;

                // Older clients let a host pick its own row, which does nothing.
                if (!ModerationController.kick(session, member) && member != session) session.send(new ErrorPacket(Opcodes.Error.NOT_HOST));

                return;
            }
        }
    }

    /**
     * Removes a member through ordinary leave and host election.
     * @param member Console to remove.
     * @param reason Validated source of the decision.
     */

    public static void eject(Session member, KickReason reason) {
        synchronized (PartyController.class) {
            Party party = member.getParty();

            // It may have left while the decision was made.
            if (party == null) return;

            Log.info("Kick party=" + party.getCode() + " session=" + member.getId() + " slot=" + party.getSlot(member) + " reason=" + reason + ".");

            // Only the host's own choice counts against it if the match fails.
            if (reason == KickReason.HOST) party.getMatch().noteHostAction(party.getHost(), Clock.now());

            party.getSanctions().noteKick(member);
            member.send(new PartyPacket(Opcodes.Party.KICKED));
            leave(member, Participation.KICKED);
        }
    }
}
