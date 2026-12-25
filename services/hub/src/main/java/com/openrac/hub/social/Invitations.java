package com.openrac.hub.social;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.net.packets.model.party.Invitation;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.hub.directory.NameLog;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.social.model.HomeEndpoint;
import com.openrac.hub.social.model.InboxMessage;
import com.openrac.hub.social.model.InvitationKind;
import com.openrac.hub.social.model.SocialCommand;
import com.openrac.hub.system.constants.SocialConstants;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * Sends friend requests, clan invitations and invitations into a running game to another player's
 * inbox.
 */

final class Invitations {
    private final HomeStore store;
    private final NameLog log;

    /**
     * @param store The homes.
     * @param log The directory's identities.
     */

    Invitations(HomeStore store, NameLog log) {
        this.store = store;
        this.log = log;
    }

    /**
     * Sends an invitation.
     * @param kind What it invites to.
     * @param command The signed command: the peer, the deadline, and an address for a game.
     * @param own The sender's home.
     * @param transaction The homes being changed.
     * @param now Epoch second.
     */

    void send(InvitationKind kind, SocialCommand command, HomeState own, HomeTransaction transaction, long now) {
        String[] fields = command.value().split(",", -1);

        // Only a game invitation has a third field, the address.
        Refusal.INVALID.unless(fields.length == (kind == InvitationKind.GAME ? 3 : 2) && fields[1].matches("[0-9]{1,12}") && PlayerKeys.isValid(fields[0]));
        String peer = log.find(fields[0]).root();
        long expires = Long.parseLong(fields[1]);

        Refusal.OWNER.unless(!peer.equals(command.root()) && !own.getBlocks().contains(peer));
        HomeState target = transaction.edit(peer);

        Refusal.OWNER.unless(!target.getBlocks().contains(command.root()));
        transaction.takeInvitationSlot(own);

        String text = switch (kind) {
            case GAME -> readAddress(command.root(), own, peer, fields[2]);
            case CLAN -> inviteToClan(command.root(), own, target, peer, now, expires);
            case FRIEND -> {
                requestFriend(command, own, target, peer, now, expires);
                yield "";
            }
        };

        target.getInbox().deliver(kind, command, text, now, expires);
    }

    /**
     * @param root The sender.
     * @param own The sender's home.
     * @param peer The recipient, who must be a friend.
     * @param encoded The game server's address, an optional join code and an optional game, in hex.
     * @return The address as the recipient sees it.
     */

    private String readAddress(String root, HomeState own, String peer, String encoded) {
        Refusal.OWNER.unless(own.getFriends().containsKey(peer) && store.isMutual(root, peer));
        Refusal.INVALID.unless(encoded.matches("[0-9a-f]{2,512}"));
        String text = new String(HexFormat.of().parseHex(encoded), StandardCharsets.US_ASCII);
        List<String> invitation = List.of(text.split(" ", -1));

        // The game comes last, from launchers of more than one online game.
        if (invitation.size() > 1 && OnlineGame.isKey(invitation.getLast())) invitation = invitation.subList(0, invitation.size() - 1);

        Refusal.INVALID.unless(invitation.size() == 1 || invitation.size() == 2 && Invitation.isValid(invitation.getLast()));
        HomeEndpoint.require(invitation.getFirst());

        return text;
    }

    /**
     * @param root The sender, who must lead a clan.
     * @param own The sender's home.
     * @param target The recipient's home, without a clan.
     * @param peer The recipient.
     * @param now Epoch second.
     * @param expires When the invitation is forgotten.
     * @return The clan's name.
     */

    private String inviteToClan(String root, HomeState own, HomeState target, String peer, long now, long expires) {
        Refusal.OWNER.unless(own.getClan() != null && own.getClan().isLeader(root) && target.getClan() == null && log.find(peer).id() > 0);
        addSent(own.getInvited(), peer, now, expires);

        return own.getClan().name();
    }

    /**
     * @param command The signed command, or the website's.
     * @param own The sender's home.
     * @param target The recipient's home.
     * @param peer The recipient.
     * @param now Epoch second.
     * @param expires When the request is forgotten.
     */

    private void requestFriend(SocialCommand command, HomeState own, HomeState target, String peer, long now, long expires) {
        Refusal.LINKED.unless(!own.getFriends().containsKey(peer));
        addSent(own.getOutgoing(), peer, now, expires);

        // Certificates of requests that are gone have nothing to prove.
        target.getApprovals().keySet().removeIf(sender -> {
            InboxMessage request = target.getInbox().get(InvitationKind.FRIEND, sender);

            return request == null || request.expires() <= now;
        });

        // Only device invitations carry a delegation certificate.
        if (!command.isFromWebsite()) target.getApprovals().put(command.root(), log.getCertificate(command.author()));
    }

    /**
     * @param sent The sender's open invitations of one kind.
     * @param peer The recipient.
     * @param now Epoch second.
     * @param expires When the new one is forgotten.
     */

    private static void addSent(Map<String, Long> sent, String peer, long now, long expires) {
        sent.values().removeIf(deadline -> deadline <= now);
        Refusal.QUOTA.unless(sent.size() < SocialConstants.MAX_INVITATIONS);
        sent.put(peer, expires);
    }
}
