package com.openrac.server.game.party;

import io.netty.channel.Channel;
import io.netty.handler.ssl.SslHandler;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.net.packets.values.Denial;
import com.openrac.common.utils.Clock;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.ServerKeys;
import com.openrac.server.controllers.ReservationController;
import com.openrac.server.game.campaign.CampaignRelay;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.discovery.ServerListing;
import com.openrac.server.system.constants.AdmissionConstants;
import com.openrac.server.system.constants.PartyConstants;

import java.util.Locale;

/**
 * Decides who may use the server and who may take a seat in a party, for typed codes, listed
 * parties, invitations and held seats alike. It keeps no state, and what it says about a party
 * only holds while the caller has the membership lock.
 */

public final class AdmissionRules {
    /**
     * Says whether a session may join a party, and why not. A reservation counts as taken.
     * @param party The party.
     * @param session The session asking.
     * @param players The game slots its console fills.
     * @param stage What was settled already.
     * @return The refusal to send, or null when it may join.
     */

    public static ErrorPacket check(Party party, Session session, int players, AdmissionStage stage) {
        // A stranger is never told that the party exists.
        if (!isKnownTo(party, session, stage)) return new ErrorPacket(Opcodes.Error.PARTY_NOT_FOUND);

        ErrorPacket refusal = checkClient(party, session);

        // Its game could not be played with the others.
        if (refusal != null) return refusal;

        refusal = checkPolicy(party, session, stage);

        // The creator's own rules keep it out.
        if (refusal != null) return refusal;

        refusal = checkPassword(party, session, stage);

        // A held seat needs no room and no open door.
        if (refusal != null || stage.isSeated()) return refusal;

        return checkRoom(party, session, players);
    }

    /**
     * @param party The party.
     * @param session The session asking.
     * @return Why the two games do not fit together, or null when they do.
     */

    private static ErrorPacket checkClient(Party party, Session session) {
        int protocol = party.getHost().getClient().getProtocol();
        boolean unsaid = session.getClient().getWidth() == 0;

        // Nor can another game read them.
        if (!isOfGame(session, party.getFamily())) return new ErrorPacket(Opcodes.Error.OTHER_GAME, party.getFamily());

        // Games of different protocols cannot read each other's frames.
        if (session.getClient().getProtocol() != protocol) return new ErrorPacket(Opcodes.Error.INCOMPATIBLE, "protocol " + protocol);

        // Versioned parties need a client that names its width.
        if (getWidth(session, party.getFamily()) < party.getSize() || unsaid && party.getSettings().isVersioned())
            return new ErrorPacket(Opcodes.Error.INCOMPATIBLE, "width " + party.getSize());

        Denial difference = party.getSettings().isCampaign() ? CampaignRelay.compare(party.getHost().getClient(), session.getClient()) : Denial.NONE;

        // Games that run in step have to be the same.
        if (difference != Denial.NONE) return new ErrorPacket(Opcodes.Error.INCOMPATIBLE, difference.name().toLowerCase(Locale.ROOT));

        // An older game would load the disc's map instead.
        if (party.getSettings().getMap().isCustom() && !session.getClient().hasMaps()) return new ErrorPacket(Opcodes.Error.INCOMPATIBLE, "custom maps");

        return null;
    }

    /**
     * Tells whether a client may name a family. Games without online rooms of their own never say
     * which they are, so any of theirs will do.
     * @param session A session.
     * @param family The family it names.
     * @return Whether the family is not another online game's.
     */

    public static boolean isOfGame(Session session, String family) {
        OnlineGame game = OnlineGame.find(family);

        return game == null || game == session.getClient().getGame();
    }

    /**
     * @param session A session.
     * @param family Its game family.
     * @return The most players a room of its game shows. A build that does not say it knows the
     * disc's rooms, and in families without any those of every size.
     */

    public static int getWidth(Session session, String family) {
        int width = session.getClient().getWidth();

        // Newer builds say it themselves.
        if (width != 0) return width;

        OnlineGame game = OnlineGame.get(family);

        return game == null ? PartyConstants.MAX_SLOTS : game.getSlots();
    }

    /**
     * @param party The party.
     * @param session The session asking.
     * @param stage What was settled already.
     * @return Why the creator's rules keep it out, or null when they do not.
     */

    private static ErrorPacket checkPolicy(Party party, Session session, AdmissionStage stage) {
        // Its owner passed the same rules.
        if (session.getClient().isBot()) return null;

        Denial denial = party.getSettings().getPolicy().getDenial(session, party.getHost(), Clock.now());
        boolean measured = denial == Denial.MEASURING || denial == Denial.PING;

        // A dropped connection says nothing about the ping it comes back with.
        if (denial == Denial.NONE || stage.isSeated() && measured) return null;

        // Newer menus say which rule it was.
        if (session.hasAdminProtocol()) return new ErrorPacket(Opcodes.Error.FILTERED, denial.name().toLowerCase(Locale.ROOT));

        return new ErrorPacket(session.hasFilters() ? Opcodes.Error.FILTERED : Opcodes.Error.PARTY_NOT_FOUND);
    }

    /**
     * @param party The party.
     * @param session The session asking.
     * @param stage What was settled already.
     * @return Why the party's lock keeps it out, or null when it is open to the session.
     */

    private static ErrorPacket checkPassword(Party party, Session session, AdmissionStage stage) {
        // Most parties have no lock.
        if (party.getSettings().getPolicy().password() == null) return null;

        // Somebody who never gave the password sees no party.
        if (stage == AdmissionStage.ASKING) return new ErrorPacket(Opcodes.Error.PARTY_NOT_FOUND);

        // A reconnect already proved both ends of the encrypted link.
        boolean secure = stage.isSeated() && session.getClient().canReconnect() || isSecure(session);

        return session.hasFilters() && secure ? null : new ErrorPacket(Opcodes.Error.SECURE_ONLY);
    }

    /**
     * @param party The party.
     * @param session The session asking.
     * @param players The game slots its console fills.
     * @return Why there is no seat for it, or null when there is.
     */

    private static ErrorPacket checkRoom(Party party, Session session, int players) {
        // A campaign always takes players, a running match not everywhere.
        if (party.getState() == MatchState.STARTED && !party.getSettings().isCampaign() && !takesNewcomer(party, session))
            return new ErrorPacket(Opcodes.Error.MATCH_STARTED);

        int taken = party.getPlayers() + ReservationController.getReserved(party, session, Clock.now()) - getBotPlaces(party, session);

        // Every player needs a place, and the console its own slot.
        if (taken + players > party.getSettings().getAdmissionSize() || !party.hasFreeSlot() && getBotPlaces(party, session) == 0)
            return new ErrorPacket(Opcodes.Error.PARTY_FULL);

        return null;
    }

    /**
     * @param party A party.
     * @param session A session that looks at it.
     * @return How many places bots would give up for the session.
     */

    static int getBotPlaces(Party party, Session session) {
        // A bot never takes another's place.
        if (session.getClient().isBot()) return 0;

        return (int) party.getMembers().stream().filter(member -> member.getClient().isBot()).count();
    }

    /**
     * @param party A party whose match runs.
     * @param session The session asking.
     * @return Whether the match can take the session in.
     */

    public static boolean takesNewcomer(Party party, Session session) {
        // The host closes the door with its own option.
        if (!party.getMatch().isOpen()) return false;

        // Older clients could always join each other.
        if (!party.getSettings().isVersioned() && !session.hasFilters()) return true;

        // One game that does not know newcomers would stop.
        return session.getClient().canJoinLate() && party.getMembers().stream().allMatch(member -> member.getClient().canJoinLate());
    }

    /**
     * @param party The party.
     * @param session The session asking.
     * @param stage What was settled already.
     * @return Whether the session may know of the party at all.
     */

    private static boolean isKnownTo(Party party, Session session, AdmissionStage stage) {
        // A verified creator renewing its own seat needs no invitation.
        boolean eligible = stage == AdmissionStage.REOPENING || party.getSettings().getPolicy().permits(session);
        Session owner = session.getClient().getOwner();

        // A bot plays in its owner's game or nowhere.
        if (owner != null) eligible = owner.getParty() == party;

        // Whoever the server, the host or the rules bar learns nothing.
        if (!isAdmitted(session) || isExpelled(party, session) || !eligible) return false;

        // Newcomers need a present host and a party that takes any.
        return stage.isSeated() || !party.getSuccession().isPending() && party.getSettings().getAdmissionSize() != 0;
    }

    /**
     * @param party The party.
     * @param session A session.
     * @return Whether a list may show the party to it.
     */

    public static boolean isVisible(Party party, Session session) {
        return party.getSettings().getPolicy().permits(session) && !isExpelled(party, session);
    }

    /**
     * @param party The party.
     * @param session A session.
     * @return Whether the party removed it for good, which only games with their own rules do.
     */

    private static boolean isExpelled(Party party, Session session) {
        return (party.getRelay().hasRules() || party.getSettings().isCampaign()) && party.getSanctions().isKicked(session);
    }

    /**
     * Checks a session against the server's password, its guest list and the region's policy,
     * which may have changed since it logged in.
     * @param session A session.
     * @return Whether it may play here now.
     */

    public static boolean isAdmitted(Session session) {
        // A locked server first asks for its password.
        if (ServerListing.getPolicy().locked() && !session.getAccess().isUnlocked()) return false;

        // A server can name the only players it takes.
        if (!session.getClient().isBot() && !AdmissionConstants.SERVER_ALLOW_KEYS.isEmpty() && !AdmissionConstants.SERVER_ALLOW_KEYS.contains(session.getPlayerKey())) return false;

        // Newer clients log in before anything else.
        return (!session.hasFilters() || session.canChat()) && session.getAccess().refresh();
    }

    /**
     * @param session A session.
     * @return Whether it completed a TLS handshake.
     */

    public static boolean isSecure(Session session) {
        return isSecure(session.getChannel());
    }

    /**
     * @param channel A client's connection.
     * @return Whether TLS is active and authenticated.
     */

    public static boolean isSecure(Channel channel) {
        ServerKey key = ServerKeys.forChannel(channel);

        // A server with a key also knows whether its proxy ended TLS.
        if (key != null) return key.secure(channel);

        SslHandler tls = channel.pipeline().get(SslHandler.class);

        return tls != null && tls.handshakeFuture().isSuccess();
    }
}
