package com.openrac.hub.social;

import com.openrac.common.database.social.FriendshipRow;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.hub.directory.NameLog;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.social.model.Friendship;
import com.openrac.hub.social.model.InboxMessage;
import com.openrac.hub.social.model.InvitationKind;
import com.openrac.hub.social.model.SocialAction;
import com.openrac.hub.social.model.SocialCommand;
import com.openrac.hub.system.constants.SocialConstants;

import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Makes and ends friendships and blocks. Every change lands on both homes in one transaction.
 */

final class Friendships {
    private final HomeStore store;
    private final NameLog log;
    private final Clans clans;

    /**
     * @param store The homes.
     * @param log The directory's identities.
     * @param clans The clans an inbox answer may join.
     */

    Friendships(HomeStore store, NameLog log, Clans clans) {
        this.store = store;
        this.log = log;
        this.clans = clans;
    }

    /**
     * Answers an inbox item.
     * @param command The accept or dismissal, naming the item.
     * @param account The recipient's identity.
     * @param own The recipient's home.
     * @param transaction The homes being changed.
     * @param now Epoch second.
     */

    void answer(SocialCommand command, Profile account, HomeState own, HomeTransaction transaction, long now) {
        InboxMessage message = own.getInbox().take(command.value(), now);
        String approval = closeRequest(message, command.root(), own, transaction);

        // A dismissal ends here.
        if (command.action() == SocialAction.DISMISS) return;

        HomeState other = transaction.edit(message.from());

        Refusal.OWNER.unless(!own.getBlocks().contains(message.from()) && !other.getBlocks().contains(command.root()));

        switch (message.kind()) {
            case CLAN -> clans.join(transaction, account, own, other, message);
            case FRIEND -> befriend(command, message, approval, own, other, now);
            // The launcher follows a game invitation by itself.
            case GAME -> throw Refusal.INVALID.create();
        }
    }

    /**
     * Answered either way, the sender's list no longer waits for the request.
     * @param message The answered item.
     * @param recipient The recipient's key.
     * @param own The recipient's home.
     * @param transaction The homes being changed.
     * @return The certificate that came with a friend request, or null.
     */

    private static String closeRequest(InboxMessage message, String recipient, HomeState own, HomeTransaction transaction) {
        // Nobody keeps a list of game invitations.
        if (message.kind() == InvitationKind.GAME) return null;

        HomeState sender = transaction.edit(message.from());

        // Clan invitations carry no certificate.
        if (message.kind() == InvitationKind.CLAN) {
            sender.getInvited().remove(recipient);
            return null;
        }

        sender.getOutgoing().remove(recipient);

        return own.getApprovals().remove(message.from());
    }

    /**
     * @param command The signed acceptance, or the website's.
     * @param message The invitation it answers.
     * @param approval The certificate that came with the invitation, or null.
     * @param own The recipient's home.
     * @param other The sender's home.
     * @param now Epoch second.
     */

    private void befriend(SocialCommand command, InboxMessage message, String approval, HomeState own, HomeState other, long now) {
        String sender = message.from();

        Refusal.INVALID.unless(!own.getFriends().containsKey(sender));
        Refusal.QUOTA.unless(own.getFriends().size() < SocialConstants.MAX_FRIENDS && other.getFriends().size() < SocialConstants.MAX_FRIENDS);

        Friendship friendship = createFriendship(command, message, approval, now);

        // They may have invited each other.
        own.getOutgoing().remove(sender);
        other.getApprovals().remove(command.root());
        other.getInbox().remove(InvitationKind.FRIEND, command.root());

        own.getFriends().put(sender, friendship);
        other.getFriends().put(command.root(), friendship);
    }

    /**
     * @param command The acceptance.
     * @param message The invitation it answers.
     * @param approval The certificate that came with the invitation, or null.
     * @param now Epoch second.
     * @return The friendship both homes store.
     */

    private Friendship createFriendship(SocialCommand command, InboxMessage message, String approval, long now) {
        // Website consent grants local friendship without portable device signatures.
        if (command.isFromWebsite() || message.signed().startsWith(WebsiteHomes.TICKET)) return new Friendship(now, "", "");

        return new Friendship(now, message.signed(), command.signed(), getCertificate(approval, message.signed()), log.getCertificate(command.author()));
    }

    /**
     * Ends a friendship or an open friend request. Unrelated clan invitations stay.
     * @param command The signed command, naming the peer.
     * @param own The player's home.
     * @param transaction The homes being changed.
     */

    void revoke(SocialCommand command, HomeState own, HomeTransaction transaction) {
        String peer = requirePeer(command);

        // The peer's home is elsewhere, or no longer mutual.
        if (isOneSided(command.root(), own, peer)) {
            HomeLinks.removeFriend(own, peer);
            return;
        }

        HomeState other = transaction.edit(log.find(peer).root());

        Refusal.MISSING.unless(own.getFriends().containsKey(peer) || other.getInbox().get(InvitationKind.FRIEND, command.root()) != null
                || own.getInbox().get(InvitationKind.FRIEND, peer) != null);
        HomeLinks.removeFriend(own, peer);
        HomeLinks.removeFriend(other, command.root());
    }

    /**
     * Ends everything between two players and keeps the other one away.
     * @param command The signed command, naming the peer.
     * @param own The player's home.
     * @param transaction The homes being changed.
     */

    void block(SocialCommand command, HomeState own, HomeTransaction transaction) {
        String peer = requirePeer(command);

        // The peer's home is elsewhere, or no longer mutual.
        if (isOneSided(command.root(), own, peer)) {
            HomeLinks.removeFriend(own, peer);
            own.block(peer);
            return;
        }

        // Guests and strangers from other hubs have no home here.
        if (log.getProfile(peer) == null) {
            own.block(peer);
            return;
        }

        HomeState other = transaction.edit(log.find(peer).root());

        Refusal.LINKED.unless(!own.getBlocks().contains(peer));
        own.getChallenges().remove(peer);
        other.getChallenges().remove(command.root());
        HomeLinks.removeAll(own, peer);
        HomeLinks.removeAll(other, command.root());
        own.block(peer);
    }

    /**
     * @param command The signed command, naming the peer.
     * @param own The player's home.
     */

    void unblock(SocialCommand command, HomeState own) {
        Refusal.MISSING.unless(own.getBlocks().remove(requirePeer(command)));
    }

    /**
     * @param command A command that names another player.
     * @return That player's key.
     */

    private static String requirePeer(SocialCommand command) {
        Refusal.OWNER.unless(PlayerKeys.isValid(command.value()) && !command.value().equals(command.root()));

        return command.value();
    }

    /**
     * Takes over confirmed pairs from the old password accounts, once each. A restart cannot undo a
     * removal or a block.
     * @param pairs Pairs whose accounts both hold a key.
     * @param now Epoch second.
     * @param open Starts a transaction per pair.
     */

    void importPairs(List<FriendshipRow> pairs, long now, Supplier<HomeTransaction> open) {
        for (FriendshipRow pair : pairs) {
            String left = findRoot(pair.firstId());
            String right = findRoot(pair.secondId());

            // The export lists each pair once, lower account first.
            if (pair.firstId() >= pair.secondId() || left == null || right == null || left.equals(right)) continue;

            // A full hub takes over what it has room for.
            if (store.getQuota().hasRoom(Set.of(left, right)) && !store.getOrEmpty(left).getImported().contains(right))
                importPair(left, right, now, open.get());
        }
    }

    /**
     * @param left An identity.
     * @param right Its old friend.
     * @param now Epoch second.
     * @param transaction The pair's own transaction.
     */

    private static void importPair(String left, String right, long now, HomeTransaction transaction) {
        HomeState first = transaction.edit(left);
        HomeState second = transaction.edit(right);

        // The next start tries again, once either has room.
        if (first.getFriends().size() >= SocialConstants.MAX_FRIENDS || second.getFriends().size() >= SocialConstants.MAX_FRIENDS) return;

        first.getImported().add(right);
        second.getImported().add(left);

        // What they decided since then counts more.
        if (!first.getBlocks().contains(right) && !second.getBlocks().contains(left) && !first.getFriends().containsKey(right)) {
            Friendship friendship = new Friendship(now, "", "");

            first.getFriends().put(right, friendship);
            second.getFriends().put(left, friendship);
        }

        transaction.commit();
    }

    /**
     * @param account An old account.
     * @return The identity that holds it, or null.
     */

    private String findRoot(long account) {
        try {
            return account > 0 ? log.find(account).root() : null;
        } catch (IllegalArgumentException unbound) {
            return null;
        }
    }

    /**
     * @param certificate The certificate stored with a decision, or null.
     * @param signed The signed decision.
     * @return That certificate, or its author's current one.
     */

    String getCertificate(String certificate, String signed) {
        // Older homes stored the decision alone.
        return certificate == null || certificate.isEmpty() ? log.getCertificate(signed.split("\\|", -1)[2]) : certificate;
    }

    /**
     * @param root The player.
     * @param own Its home.
     * @param peer A friend.
     * @return Whether only this side knows of the friendship.
     */

    private boolean isOneSided(String root, HomeState own, String peer) {
        return own.getCarried().containsKey(peer) && !store.isMutual(root, peer);
    }
}
