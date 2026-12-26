package com.openrac.server.controllers;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.out.AccountPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.utils.Clock;
import com.openrac.common.utils.auth.LoginProof;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.party.BotTicket;
import com.openrac.server.game.party.KickReason;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.datagrams.SecureLink;
import com.openrac.server.system.constants.BotConstants;
import com.openrac.server.system.constants.PartyConstants;

import java.security.SecureRandom;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * Lets a host fill its game with bots. A bot is another game its own console runs, and it logs in
 * with a ticket the host asked for. It plays only while that host's console is in the game, gives
 * its place to any player and is never ranked. The open tickets are guarded by the membership
 * lock, the monitor of {@link PartyController}; methods without a lock of their own are called with
 * it held.
 */

public class BotController {
    private static final SecureRandom random = new SecureRandom();
    private static final Map<String, BotTicket> tickets = new HashMap<>(); // Not yet used, by their secret.

    /**
     * Tells a player how many bots its game may have: at the login for its menus, then as the host.
     * @param host The player.
     */

    static void offer(Session host) {
        // Only newer games can run one.
        if (!canOwn(host)) return;

        OutgoingPacket packet = new OutgoingPacket(Packets.INVITE.ordinal(), Opcodes.InviteReply.BOT_LIMIT.ordinal());

        packet.writeUnsignedByte(BotConstants.MAX_BOTS);
        host.send(packet);
    }

    /**
     * Gives a host the ticket of one bot, or an empty one when its game cannot take it.
     * @param host The session asking.
     * @param now The time, as Clock.now().
     */

    public static void issue(Session host, long now) {
        synchronized (PartyController.class) {
            tickets.values().removeIf(ticket -> !ticket.isValid(now));

            String secret = "";

            // The host learns that there is no place, and asks no more.
            if (canAdd(host)) {
                byte[] bytes = new byte[BotConstants.TICKET_BYTES];

                random.nextBytes(bytes);
                secret = HexFormat.of().formatHex(bytes);
                tickets.put(secret, new BotTicket(host, host.getParty(), now + BotConstants.TICKET_MILLIS));
            }

            OutgoingPacket packet = new OutgoingPacket(Packets.INVITE.ordinal(), Opcodes.InviteReply.BOT_TICKET.ordinal());

            packet.writeString(secret);
            host.send(packet);
        }
    }

    /**
     * Logs in a bot with its host's ticket.
     * @param session The session answering the challenge.
     * @param secret The ticket.
     */

    public static void logIn(Session session, String secret) {
        synchronized (PartyController.class) {
            BotTicket ticket = tickets.remove(secret);

            // A bot logs in once, over the same kind of link.
            if (!LoginProof.guest(session.getChannel()) || session.getParty() != null || !session.getInstallId().isEmpty() || ticket == null || !ticket.isValid(Clock.now())) {
                LoginProof.refuse(session.getChannel());
                return;
            }

            session.getClient().setOwner(ticket.owner());
            session.identify(chooseName(ticket), "", PlayerKeys.hash(secret), 0);
            // Whoever runs the bot gave the server's password.
            session.getAccess().setUnlocked(true);
        }

        Log.info("Login accepted session=" + session.getId() + " account=0 method=bot owner=" + session.getClient().getOwner().getId());
        session.send(new AccountPacket(0, session.getName(), "", false));
        SecureLink.offer(session);
        MapController.welcome(session);
    }

    /**
     * Takes a bot to its owner's game, by the ordinary reservation.
     * @param bot The session asking.
     */

    public static void follow(Session bot) {
        synchronized (PartyController.class) {
            Session owner = bot.getClient().getOwner();

            // The owner may have left while the bot was starting.
            if (owner == null || owner.getParty() == null) {
                AdmissionController.refuse(bot, Opcodes.Error.PARTY_NOT_FOUND);
                return;
            }

            ReservationController.follow(bot, owner, 1);
        }
    }

    /**
     * Sends the bots of a player away, as the console that runs them leaves.
     * @param owner The player leaving its party.
     * @param party The party.
     */

    static void release(Session owner, Party party) {
        tickets.values().removeIf(ticket -> ticket.owner() == owner);

        for (Session member : List.copyOf(party.getMembers())) if (member.getClient().getOwner() == owner) MembershipController.eject(member, KickReason.BOT);
    }

    /**
     * Sends as many bots away as a player needs places.
     * @param session The player coming.
     * @param party The party it comes to.
     */

    static void makeRoom(Session session, Party party) {
        // A bot never takes another's place.
        if (session.getClient().isBot()) return;

        for (Session member : List.copyOf(party.getMembers())) {
            // The newest rules of the room count places as the admission did.
            if (party.getPlayers() + session.getPlayers() <= party.getSettings().getAdmissionSize() && party.hasFreeSlot()) return;

            if (member.getClient().isBot()) MembershipController.eject(member, KickReason.BOT);
        }
    }

    /**
     * @param host A session.
     * @return Whether its game can run bots, and the server takes them.
     */

    private static boolean canOwn(Session host) {
        return BotConstants.MAX_BOTS > 0 && host.getClient().hasExtension(CapabilityConstants.EXT_BOTS) && !host.getClient().isBot();
    }

    /**
     * @param host The session asking for a bot.
     * @return Whether its game has a place for one more.
     */

    private static boolean canAdd(Session host) {
        Party party = host.getParty();

        // Only the host fills its game, and ranked matches stay closed.
        if (party == null || !party.isHost(host) || !canOwn(host) || !PartyConstants.VERSIONED_FAMILY.equals(party.getFamily()) || party.getMatch().getTracker() != null)
            return false;

        long waiting = tickets.values().stream().filter(ticket -> ticket.party() == party).count();
        long bots = party.getMembers().stream().filter(member -> member.getClient().isBot()).count();

        return waiting + bots < BotConstants.MAX_BOTS && waiting + party.getPlayers() < party.getSettings().getAdmissionSize();
    }

    /**
     * A bot is named at its login, before it joins, so bots still on their way count too.
     * @param ticket The ticket a bot logs in with.
     * @return The first name nobody in its party and no other bot of its owner has.
     */

    private static String chooseName(BotTicket ticket) {
        Party party = ticket.party();
        List<String> taken = SessionController.getSessions().stream()
                .filter(session -> session.getParty() == party || session.getClient().getOwner() == ticket.owner()).map(Session::getName).toList();

        return BotConstants.NAMES.stream().map(name -> BotConstants.NAME_PREFIX + name).filter(name -> !taken.contains(name)).findFirst()
                .orElse(BotConstants.NAME_PREFIX + party.getPlayers());
    }
}
