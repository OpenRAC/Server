package com.openrac.hub.social;

import com.openrac.hub.directory.Profile;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.social.model.Clan;
import com.openrac.hub.social.model.InboxMessage;
import com.openrac.hub.social.model.InvitationKind;
import com.openrac.hub.social.model.SocialAction;
import com.openrac.hub.social.model.SocialCommand;
import com.openrac.hub.system.constants.ClanConstants;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Predicate;

/**
 * Clans and who is in them. One roster per player, published to every member in the same
 * transaction.
 */

final class Clans {
    private final HomeStore store;
    private final ClanChallenges challenges;

    /**
     * @param store The homes.
     */

    Clans(HomeStore store) {
        this.store = store;
        challenges = new ClanChallenges(this);
    }

    /**
     * Founds a clan.
     * @param command The signed command: the name and an optional tag.
     * @param account The founder's identity.
     * @param own The founder's home.
     * @param transaction The homes being changed.
     */

    void create(SocialCommand command, Profile account, HomeState own, HomeTransaction transaction) {
        String[] fields = command.value().split(",", -1);
        String name = fields[0];
        String tag = fields.length == 2 ? fields[1] : "";

        Refusal.INVALID.unless(own.getClan() == null && account.id() > 0 && fields.length <= 2 && tag.matches(ClanConstants.TAG_PATTERN)
                && name.matches(ClanConstants.NAME_PATTERN) && !name.isBlank());

        // A clan keeps its number after its founder left it.
        for (HomeState home : store.getClanHomes())
            Refusal.LINKED.unless(home.getClan().id() != account.id() && !home.getClan().name().equalsIgnoreCase(name));

        declineOthers(transaction, command.root(), own);
        own.setTag(tag);
        own.joinClan(new Clan(account.id(), name, command.root(), List.of(command.root()), 0, ""));
    }

    /**
     * Runs a leader's command, or lets a member leave.
     * @param command The signed command.
     * @param own The player's home.
     * @param transaction The homes being changed.
     * @param now Epoch second.
     */

    void manage(SocialCommand command, HomeState own, HomeTransaction transaction, long now) {
        Clan clan = own.getClan();
        boolean leaving = command.action() == SocialAction.KICK && command.value().equals(command.root());

        // Members may only take themselves out.
        Refusal.OWNER.unless(clan != null && (clan.isLeader(command.root()) || leaving));

        switch (command.action()) {
            case CHALLENGE -> challenges.send(command, own, transaction, now);
            case AGREE, DECLINE, CANCEL_MATCH -> challenges.answer(command, own, transaction, now);
            case DISBAND -> disband(transaction, clan);
            case WITHDRAW -> withdraw(command, own, transaction);
            case NOTICE -> postNotice(command, clan, transaction);
            case KICK -> remove(transaction, command.value(), clan);
            case LEADER -> handOver(command.value(), clan, transaction);
            default -> throw Refusal.INVALID.create();
        }
    }

    /**
     * Takes back a clan invitation.
     * @param command The signed command, naming the invited player.
     * @param own The leader's home.
     * @param transaction The homes being changed.
     */

    private static void withdraw(SocialCommand command, HomeState own, HomeTransaction transaction) {
        Refusal.MISSING.unless(own.getInvited().remove(command.value()) != null);
        transaction.edit(command.value()).getInbox().remove(InvitationKind.CLAN, command.root());
    }

    /**
     * Replaces the one bulletin the game's clan screen shows. A stale edit cannot overwrite a message
     * posted since that screen opened.
     * @param command The signed command: the bulletin's number and the new text in hex.
     * @param clan The clan.
     * @param transaction The homes being changed.
     */

    private static void postNotice(SocialCommand command, Clan clan, HomeTransaction transaction) {
        String[] fields = command.value().split(",", -1);

        Refusal.STALE.unless(fields.length == 2 && fields[0].equals(Integer.toString(clan.messageId())) && fields[1].matches(ClanConstants.NOTICE_PATTERN));
        String text = new String(HexFormat.of().parseHex(fields[1]), StandardCharsets.US_ASCII);

        Refusal.INVALID.unless(text.matches("[ -~]*"));
        publish(transaction, clan.withMessage(text));
    }

    /**
     * Makes another member the leader.
     * @param member The next leader.
     * @param clan The clan.
     * @param transaction The homes being changed.
     */

    private static void handOver(String member, Clan clan, HomeTransaction transaction) {
        Refusal.MISSING.unless(clan.members().contains(member));
        cancelInvitations(transaction, clan.leader());
        publish(transaction, clan.withMembers(member, clan.members()));
    }

    /**
     * Joins the clan an invitation names.
     * @param transaction The homes being changed.
     * @param account The new member's identity.
     * @param own The new member's home.
     * @param leader The leader's home.
     * @param message The invitation.
     */

    void join(HomeTransaction transaction, Profile account, HomeState own, HomeState leader, InboxMessage message) {
        Clan clan = leader.getClan();

        // The sender may have handed the clan over since.
        Refusal.OWNER.unless(account.id() > 0 && clan != null && clan.isLeader(message.from()));
        Refusal.OWNER.unless(own.getClan() == null && clan.name().equals(message.text()) && clan.members().size() < ClanConstants.MAX_MEMBERS);

        List<String> members = new ArrayList<>(clan.members());

        members.add(account.root());
        own.setTag(leader.getTag());
        declineOthers(transaction, account.root(), own);
        publish(transaction, clan.withMembers(clan.leader(), members));
    }

    /**
     * Takes a member out. The longest-standing one left succeeds a leader.
     * @param transaction The homes being changed.
     * @param root The member.
     * @param clan The clan.
     */

    void remove(HomeTransaction transaction, String root, Clan clan) {
        List<String> members = new ArrayList<>(clan.members());

        Refusal.MISSING.unless(members.remove(root));

        // A leader's invitations and challenges end with the office.
        if (clan.isLeader(root)) cancelInvitations(transaction, root);

        transaction.edit(root).leaveClan();

        // The last member takes the clan along.
        if (members.isEmpty()) return;

        publish(transaction, clan.withMembers(clan.isLeader(root) ? members.getFirst() : clan.leader(), members));
    }

    /**
     * Ends a clan.
     * @param transaction The homes being changed.
     * @param clan The clan.
     */

    void disband(HomeTransaction transaction, Clan clan) {
        cancelInvitations(transaction, clan.leader());

        for (String member : clan.members()) transaction.edit(member).leaveClan();
    }

    /**
     * Empties the bulletin, for an operator.
     * @param transaction The homes being changed.
     * @param clan The clan.
     */

    void clearNotice(HomeTransaction transaction, Clan clan) {
        publish(transaction, clan.withMessage(""));
    }

    /**
     * Withdraws a leader's open invitations and challenges.
     * @param transaction The homes being changed.
     * @param leader The leader.
     */

    private static void cancelInvitations(HomeTransaction transaction, String leader) {
        HomeState sender = transaction.edit(leader);

        for (String peer : sender.getInvited().keySet()) transaction.edit(peer).getInbox().remove(InvitationKind.CLAN, leader);
        sender.getInvited().clear();

        for (String peer : sender.getChallenges().keySet()) transaction.edit(peer).getChallenges().remove(leader);
        sender.getChallenges().clear();
    }

    /**
     * A player is in one clan at a time, so other invitations are answered too.
     * @param transaction The homes being changed.
     * @param root The new member.
     * @param own Its home.
     */

    private static void declineOthers(HomeTransaction transaction, String root, HomeState own) {
        for (InboxMessage message : own.getInbox().getAll()) {
            // Friend and game invitations have nothing to do with it.
            if (message.kind() != InvitationKind.CLAN) continue;

            transaction.edit(message.from()).getInvited().remove(root);
            own.getInbox().remove(InvitationKind.CLAN, message.from());
        }
    }

    /**
     * @param transaction The homes being changed.
     * @param clan The next publication.
     */

    private static void publish(HomeTransaction transaction, Clan clan) {
        for (String member : clan.members()) transaction.edit(member).joinClan(clan);
    }

    /**
     * @param id A clan's number.
     * @return The clan.
     */

    Clan find(long id) {
        return find(clan -> clan.id() == id);
    }

    /**
     * @param query A number behind a #, or a name in any case.
     * @return The clan.
     */

    Clan find(String query) {
        return find(clan -> query.equals("#" + clan.id()) || query.equalsIgnoreCase(clan.name()));
    }

    /**
     * @param condition What the clan must be.
     * @return The first such clan.
     */

    private Clan find(Predicate<Clan> condition) {
        return store.getClanHomes().stream().map(HomeState::getClan).filter(condition).findFirst().orElseThrow(Refusal.MISSING::create);
    }
}
