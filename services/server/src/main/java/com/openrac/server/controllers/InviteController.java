package com.openrac.server.controllers;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.values.Denial;
import com.openrac.common.net.packets.values.InviteStatus;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.server.game.campaign.CampaignRelay;
import com.openrac.server.game.chat.Social;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.game.party.AdmissionStage;
import com.openrac.server.game.party.GameInvite;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.party.PartySerializer;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.InviteConstants;
import com.openrac.server.system.constants.PartyConstants;

import java.nio.BufferUnderflowException;
import java.security.SecureRandom;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Passes on invitations to games and lists the players who can be invited. An invitation works
 * once and only stands in for a party's password and for its being hidden. The open ones are
 * guarded by the membership lock, the monitor of {@link PartyController}; methods without a lock
 * of their own are called with it held.
 */

public class InviteController {
    private static final SecureRandom random = new SecureRandom();
    private static final Map<Long, GameInvite> inbox = new HashMap<>(); // Unanswered, by the number each recipient was given.

    /**
     * Invites a player to the sender's game.
     * @param sender The session inviting.
     * @param target The player's session id.
     * @param now The time, as Clock.now().
     */

    public static void invite(Session sender, int target, long now) {
        synchronized (PartyController.class) {
            requireReady(sender);

            Session recipient = SessionController.get(target);

            // The sender only hears that it did not go out, never why.
            if (!canInvite(sender, recipient)) {
                answer(sender, InviteStatus.REFUSED);
                return;
            }

            long id;

            // Zero stands for no invitation, and an id names one alone.
            do id = random.nextLong();
            while (id == 0 || inbox.containsKey(id));

            Party party = sender.getParty();

            inbox.put(id, new GameInvite(sender, recipient, party, party.getSettings().getRevision(), now + InviteConstants.LIFETIME_SECONDS * 1000L));
            recipient.send(describe(id, sender, party));
            answer(sender, InviteStatus.SENT);
        }
    }

    /**
     * Writes an invitation as its recipient sees it.
     * @param id Its number.
     * @param sender The session inviting.
     * @param party The party it leads to.
     * @return The packet.
     */

    private static OutgoingPacket describe(long id, Session sender, Party party) {
        OutgoingPacket packet = create(Opcodes.InviteReply.INVITATION);

        packet.writeLong(id);
        packet.writeUnsignedByte(InviteConstants.LIFETIME_SECONDS);
        packet.append(sender.serialize());
        packet.writeLong(sender.getAccountId());
        packet.writeUnsignedByte(party.getPlayers());
        packet.writeUnsignedByte(party.getSize());
        PartySerializer.appendAdvert(party, packet);

        return packet;
    }

    /**
     * Takes an invitation up, which leads to the ordinary reservation.
     * @param viewer The session answering.
     * @param id The invitation's number.
     * @param players The game slots its console fills.
     * @param now The time, as Clock.now().
     */

    public static void accept(Session viewer, long id, int players, long now) {
        synchronized (PartyController.class) {
            requireReady(viewer);

            GameInvite invite = take(viewer, id);

            // It was another player's, came too late or its sender moved on.
            if (invite == null || !invite.isValid(now) || !canLead(invite.sender(), viewer, invite.party())) {
                AdmissionController.refuse(viewer, Opcodes.Error.PARTY_NOT_FOUND);
                return;
            }

            ReservationController.follow(viewer, invite.sender(), players);
        }
    }

    /**
     * Turns an invitation down, without a word to its sender.
     * @param viewer The session answering.
     * @param id The invitation's number.
     */

    public static void decline(Session viewer, long id) {
        synchronized (PartyController.class) {
            requireReady(viewer);
            take(viewer, id);
        }
    }

    /**
     * Uses up a player's invitation.
     * @param viewer The session answering.
     * @param id The invitation's number.
     * @return The invitation, or null when the session has none with that number.
     */

    private static GameInvite take(Session viewer, long id) {
        GameInvite invite = inbox.get(id);

        // Only its recipient can answer it.
        if (invite == null || invite.recipient() != viewer) return null;

        inbox.remove(id);
        withdraw(viewer, id);

        return invite;
    }

    /**
     * Joins a friend's game. This only locates an open game: it never uses up nor creates an
     * invitation.
     * @param viewer The session asking.
     * @param target The friend's session id.
     * @param players The game slots the session's console fills.
     */

    public static void join(Session viewer, int target, int players) {
        synchronized (PartyController.class) {
            requireReady(viewer);

            Session friend = SessionController.get(target);

            // Neither a blocked nor a muted player leads anybody anywhere.
            if (!isReady(friend) || friend.getAccess().isChatMuted() || Social.isBlocked(viewer, friend) || !isJoinable(friend.getParty(), viewer, players)) {
                AdmissionController.refuse(viewer, Opcodes.Error.PARTY_NOT_FOUND);
                return;
            }

            ReservationController.follow(viewer, friend, players);
        }
    }

    /**
     * Sends a page of the players online, each with the code of its game when the viewer could join.
     * @param viewer The session asking.
     * @param after The last session id of the page before, 0 for the first.
     * @param players The game slots the session's console fills.
     */

    public static void list(Session viewer, int after, int players) {
        synchronized (PartyController.class) {
            requireReady(viewer);

            // One more than a page tells whether another follows.
            List<Session> found = SessionController.getSessions().stream()
                    .filter(peer -> peer != viewer && peer.getId() > after && isReady(peer)
                            && peer.getClient().getGame() == viewer.getClient().getGame() && !Social.isBlocked(viewer, peer))
                    .sorted(Comparator.comparingInt(Session::getId)).limit(InviteConstants.DIRECTORY_PAGE + 1).toList();
            List<Session> page = found.subList(0, Math.min(found.size(), InviteConstants.DIRECTORY_PAGE));
            OutgoingPacket reply = create(Opcodes.InviteReply.DIRECTORY);

            reply.writeUnsignedByte(found.size() > page.size() ? 1 : 0);
            reply.writeUnsignedByte(page.size());

            for (Session peer : page) {
                Party party = peer.getParty();

                reply.append(peer.serialize());
                reply.writeLong(peer.getAccountId());
                reply.writeString(peer.getContactKey());
                // A game the viewer could not join is not mentioned.
                reply.writeString(isJoinable(party, viewer, players) ? party.getCode() : "");
            }

            viewer.send(reply);
        }
    }

    /**
     * Withdraws the invitations that are out of time or lead nowhere any more.
     * @param now The time, as Clock.now().
     */

    public static void expire(long now) {
        inbox.entrySet().removeIf(entry -> {
            GameInvite invite = entry.getValue();
            Session recipient = invite.recipient();

            // A recipient that dropped may still come back to it.
            if (invite.isValid(now) && (recipient.isAway() || recipient.getChannel().isActive())) return false;

            withdraw(recipient, entry.getKey());

            return true;
        });
    }

    /**
     * Tells a player that an invitation is gone.
     * @param viewer The player.
     * @param id The invitation's number.
     */

    private static void withdraw(Session viewer, long id) {
        OutgoingPacket reply = create(Opcodes.InviteReply.REMOVED);

        reply.writeLong(id);
        viewer.send(reply);
    }

    /**
     * Tells a player whether its invitation went out.
     * @param sender The player.
     * @param status The answer.
     */

    private static void answer(Session sender, InviteStatus status) {
        OutgoingPacket reply = create(Opcodes.InviteReply.STATUS);

        reply.writeUnsignedByte(status.ordinal());
        sender.send(reply);
    }

    /**
     * @param opcode What the server sends.
     * @return The packet, to be completed.
     */

    private static OutgoingPacket create(Opcodes.InviteReply opcode) {
        return new OutgoingPacket(Packets.INVITE.ordinal(), opcode.ordinal());
    }

    /**
     * Refuses a client that never negotiated invitations, like any malformed packet.
     * @param viewer The session asking.
     */

    private static void requireReady(Session viewer) {
        // The packet handler closes the connection on this.
        if (!isReady(viewer)) throw new BufferUnderflowException();
    }

    /**
     * @param sender The session inviting.
     * @param recipient The player it names, or null.
     * @return Whether the invitation may go out now.
     */

    private static boolean canInvite(Session sender, Session recipient) {
        Party party = sender.getParty();

        // It takes a game to invite to and somebody who can answer.
        if (party == null || !isReady(recipient) || sender == recipient || !plays(recipient, party)) return false;

        // A muted or blocked player reaches nobody.
        if (sender.getAccess().isChatMuted() || recipient.getParty() == party || Social.isBlocked(sender, recipient)) return false;

        // The party's own lists still count, and so does the sender's rate.
        if (!AdmissionRules.isVisible(party, recipient) || !sender.getSocial().takeInvite() || inbox.size() >= InviteConstants.MAX_INVITATIONS) return false;

        return inbox.values().stream().filter(invite -> invite.recipient() == recipient).count() < InviteConstants.MAX_INVITATIONS_PER_PLAYER
                && inbox.values().stream().noneMatch(invite -> invite.sender() == sender && invite.recipient() == recipient && invite.party() == party);
    }

    /**
     * @param session A session, or null.
     * @return Whether it is here, admitted and shows invitations.
     */

    private static boolean isReady(Session session) {
        return session != null && session.getClient().hasExtension(CapabilityConstants.EXT_INVITES)
                && session.getCard() != null && !session.isAway() && session.getChannel().isActive() && session.canChat()
                && AdmissionRules.isAdmitted(session);
    }

    /**
     * @param player A session.
     * @param party A party.
     * @return Whether the player's disc is of the party's game.
     */

    private static boolean plays(Session player, Party party) {
        // A campaign also needs the same build on the same disc.
        if (party.getSettings().isCampaign()) return CampaignRelay.compare(party.getHost().getClient(), player.getClient()) == Denial.NONE;

        return player.getClient().getGame().getFamily().equals(party.getFamily());
    }

    /**
     * @param party A party, or null.
     * @param viewer The session looking at it.
     * @param players The game slots its console fills.
     * @return Whether the session could join it without an invitation.
     */

    private static boolean isJoinable(Party party, Session viewer, int players) {
        return party != null && plays(viewer, party) && !party.getSettings().getPolicy().isHidden()
                && AdmissionRules.check(party, viewer, players, AdmissionStage.ASKING) == null;
    }

    /**
     * @param inviter The player whose game it is.
     * @param viewer The session following it.
     * @param party The party it was invited to.
     * @return Whether the player is still there and may be followed.
     */

    static boolean canLead(Session inviter, Session viewer, Party party) {
        return isReady(inviter) && inviter.getParty() == party && !Social.isBlocked(inviter, viewer) && !inviter.getAccess().isChatMuted();
    }
}
