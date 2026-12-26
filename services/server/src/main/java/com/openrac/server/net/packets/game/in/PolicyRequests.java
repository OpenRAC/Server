package com.openrac.server.net.packets.game.in;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.party.Invitation;
import com.openrac.common.system.constants.CampaignConstants;
import com.openrac.common.system.constants.RoomConstants;
import com.openrac.common.utils.Clock;
import com.openrac.server.controllers.AdmissionController;
import com.openrac.server.controllers.ListingController;
import com.openrac.server.controllers.ReservationController;
import com.openrac.server.game.campaign.CampaignRelay;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.game.party.PartyPolicy;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.PartyConstants;

import java.nio.BufferUnderflowException;
import java.util.Locale;

/**
 * Reads the party requests that carry a policy version: unlocking the server, confirming a seat,
 * listing, creating and joining. Anything malformed is thrown out like a short packet, and a
 * password never ends up in a name or an advert.
 */

final class PolicyRequests {
    /**
     * Reads a request and runs it.
     * @param session The session asking.
     * @param opcode What it asks for.
     * @param payload The rest of the request.
     */

    static void receive(Session session, Opcodes.Party opcode, InputBuffer payload) {
        requireThat(session.hasFilters() && payload.readUnsignedByte() == RoomConstants.POLICY_VERSION);

        // The password comes before everything the server admits a player to.
        if (opcode == Opcodes.Party.CHANNEL2) {
            AdmissionController.unlock(session, readPassword(payload));
            return;
        }

        // The rules may have changed since the login.
        if (!AdmissionRules.isAdmitted(session)) {
            AdmissionController.refuse(session, Opcodes.Error.PARTY_NOT_FOUND);
            return;
        }

        // A seat is confirmed with nothing but its token.
        if (opcode == Opcodes.Party.RESERVED) {
            requireThat(payload.size() == Long.BYTES);
            ReservationController.confirm(session, payload.readLong(), Clock.now());
            return;
        }

        String family = payload.readStrictString(PartyConstants.MAX_FAMILY_LENGTH);
        int players = payload.readUnsignedByte();

        requireThat(isFamily(session, family, players) && players >= 1 && players <= PartyConstants.MAX_VERSIONED_PLAYERS);

        switch (opcode) {
            case LIST2 -> {
                requireThat(payload.size() == 0);
                ListingController.sendVersioned(session, family, players);
            }
            case CREATE2 -> create(session, family, players, payload);
            default -> join(session, family, players, payload);
        }
    }

    /**
     * Reads a request to open a party with a policy.
     * @param session The session asking.
     * @param family The session's game family.
     * @param players The game slots its console fills.
     * @param payload The rest of the request.
     */

    private static void create(Session session, String family, int players, InputBuffer payload) {
        int size = payload.readUnsignedByte();
        String name = PartyFields.cleanDescription(payload.readStrictString(PartyConstants.MAX_NAME_BYTES));
        PartyPolicy policy = PartyPolicy.read(payload);

        // Nobody opens a campaign for himself alone.
        requireThat(size >= CampaignConstants.MIN_PLAYERS || !CampaignRelay.isCampaign(family));

        // Older menus know no ping, voice or idle rules.
        if (session.hasAdminProtocol()) policy = policy.readRules(payload);

        String secret = readPassword(payload);

        // The players a creator names never travel over an open link.
        if (policy.namesPlayers() && !AdmissionRules.isSecure(session)) {
            AdmissionController.refuse(session, Opcodes.Error.SECURE_ONLY);
            return;
        }

        // The creator has to fit its own rules.
        if (!canCreate(session, players, size, policy)) {
            AdmissionController.refuse(session, Opcodes.Error.FILTERED);
            return;
        }

        // Neither does its password.
        if (!secret.isEmpty() && !AdmissionRules.isSecure(session)) {
            AdmissionController.refuse(session, Opcodes.Error.SECURE_ONLY);
            return;
        }

        // A password takes a while to digest.
        if (secret.isEmpty()) ReservationController.open(session, name, family, players, size, policy);
        else ReservationController.openLocked(session, name, family, players, size, policy, secret);
    }

    /**
     * Reads a request for a seat: in any party, in one from the list, or in one named by its code.
     * @param session The session asking.
     * @param family The session's game family.
     * @param players The game slots its console fills.
     * @param payload The rest of the request.
     */

    private static void join(Session session, String family, int players, InputBuffer payload) {
        int route = payload.readUnsignedByte();
        String code = payload.readStrictString(PartyConstants.CODE_LENGTH);
        int revision = payload.readInt();
        String secret = readPassword(payload);
        boolean finds = route == RoomConstants.JOIN_FIND;

        requireThat(route <= RoomConstants.JOIN_INVITE && finds == code.isEmpty());
        // Any party has neither a revision nor a password yet.
        requireThat(!finds || revision == 0 && secret.isEmpty());

        // A social invitation locates a room without granting admission.
        if (route == RoomConstants.JOIN_INVITE && !Invitation.isValid(code)) AdmissionController.refuse(session, Opcodes.Error.PARTY_NOT_FOUND);
        else if (!secret.isEmpty() && !AdmissionRules.isSecure(session)) AdmissionController.refuse(session, Opcodes.Error.SECURE_ONLY);
        else ReservationController.request(session, family, players, code.toUpperCase(Locale.ROOT), revision, secret);
    }

    /**
     * Reads the password every such request ends with.
     * @param payload The rest of the request.
     * @return The password, empty for none.
     */

    private static String readPassword(InputBuffer payload) {
        String secret = payload.readStrictString(RoomConstants.PASSWORD_BYTES);

        requireThat(payload.size() == 0 && secret.chars().noneMatch(Character::isISOControl));

        return secret;
    }

    /**
     * Throws a malformed request out like a short packet, which closes the connection.
     * @param valid Whether the request is well formed so far.
     */

    private static void requireThat(boolean valid) {
        // No real client sends one, so it gets no answer.
        if (!valid) throw new BufferUnderflowException();
    }

    /**
     * @param session The session asking.
     * @param family The family it names.
     * @param players The game slots its console fills.
     * @return Whether its game plays in rooms of that family.
     */

    private static boolean isFamily(Session session, String family, int players) {
        // One console fills one place of a campaign.
        if (CampaignRelay.isCampaign(family)) return players == 1 && AdmissionRules.isOfGame(session, family) && CampaignRelay.isCapable(session.getClient());

        return session.getClient().getGame().getFamily().equals(family);
    }

    /**
     * @param session The session asking.
     * @param players The game slots its console fills.
     * @param size The game slots it asks for.
     * @param policy Who may join, and how.
     * @return Whether the party would have room for its creator, whom its own rules admit, and
     * whether a creator that names players is one itself.
     */

    private static boolean canCreate(Session session, int players, int size, PartyPolicy policy) {
        return size >= players && size <= PartyConstants.MAX_SLOTS && players <= session.getClient().getWidth() && policy.allows(session.getCard())
                && (!policy.namesPlayers() || !session.getPlayerKey().isEmpty());
    }
}
