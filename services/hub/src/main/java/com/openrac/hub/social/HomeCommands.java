package com.openrac.hub.social;

import com.openrac.hub.directory.NameLog;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.social.model.HomeEndpoint;
import com.openrac.hub.social.model.InvitationKind;
import com.openrac.hub.social.model.SocialAction;
import com.openrac.hub.social.model.SocialCommand;
import com.openrac.hub.system.constants.SocialConstants;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

/**
 * Applies a signed command to the homes it affects. The caller checked its device and revision, and
 * commits the transaction.
 */

final class HomeCommands {
    private final MirrorSettings settings;
    private final Clans clans;
    private final Friendships friendships;
    private final Invitations invitations;

    /**
     * @param store The homes.
     * @param log The directory's identities.
     * @param settings Where this hub's homes live.
     * @param clans The clans.
     * @param friendships The friendships.
     */

    HomeCommands(HomeStore store, NameLog log, MirrorSettings settings, Clans clans, Friendships friendships) {
        this.settings = settings;
        this.clans = clans;
        this.friendships = friendships;
        this.invitations = new Invitations(store, log);
    }

    /**
     * Applies one command.
     * @param command The command.
     * @param account The player's identity.
     * @param own The player's home, to change.
     * @param transaction The homes being changed.
     * @param now Epoch second.
     */

    void apply(SocialCommand command, Profile account, HomeState own, HomeTransaction transaction, long now) {
        // Only a carried friendship, with its proofs, is longer.
        Refusal.QUOTA.unless(command.action() == SocialAction.PAIR || command.signed().length() <= SocialConstants.MAX_COMMAND_LENGTH);

        switch (command.action()) {
            case PAIR -> CarriedFriendship.restore(command, own, now);
            case PROFILE -> setHomes(command, account, own);
            case BLOB, CLEAR -> own.setAddressBook(own.getAddressBook().write(command));
            case BACKUP, TRUST -> setRecovery(command, account, own, now);
            case VISIBLE -> setVisible(command, own);
            case INVITE -> invitations.send(InvitationKind.FRIEND, command, own, transaction, now);
            case JOIN -> invitations.send(InvitationKind.GAME, command, own, transaction, now);
            case CLAN_INVITE -> invitations.send(InvitationKind.CLAN, command, own, transaction, now);
            case ACCEPT, DISMISS -> friendships.answer(command, account, own, transaction, now);
            case REVOKE -> friendships.revoke(command, own, transaction);
            case BLOCK -> friendships.block(command, own, transaction);
            case UNBLOCK -> friendships.unblock(command, own);
            case CLAN -> clans.create(command, account, own, transaction);
            default -> clans.manage(command, own, transaction, now);
        }

        // Every lookup carries these, so together they must fit its reply.
        if (command.action().isPublic()) HomeQuota.requireSize(own.getProfile(), own.getAddressBook().signed(), own.getRecovery().getBackup());
    }

    /**
     * Moves the player to other homes, of which this hub must stay the first.
     * @param command The signed list.
     * @param account The player's identity.
     * @param own The player's home.
     */

    private void setHomes(SocialCommand command, Profile account, HomeState own) {
        List<String> homes = readHomes(command.value(), account.getDisplayName());

        Refusal.HOME.unless(settings.isServed(homes));
        own.setHomes(command.signed(), homes);
    }

    /**
     * Reads the public name and ordered home endpoints, before the hub's own policy applies.
     * @param value The name in hex, a semicolon and the addresses.
     * @param name The name the player has.
     * @return The addresses.
     */

    static List<String> readHomes(String value, String name) {
        String[] fields = value.split(";", -1);

        Refusal.OWNER.unless(fields.length == 2 && fields[0].equals(HexFormat.of().formatHex(name.getBytes(StandardCharsets.US_ASCII))));
        List<String> homes = List.of(fields[1].split(",", -1));

        Refusal.QUOTA.unless(homes.size() <= SocialConstants.MAX_ENDPOINTS && Set.copyOf(homes).size() == homes.size());
        homes.forEach(HomeEndpoint::require);

        return homes;
    }

    /**
     * @param command The signed backup or trustees.
     * @param account The player's identity.
     * @param own The player's home.
     * @param now Epoch second.
     */

    private static void setRecovery(SocialCommand command, Profile account, HomeState own, long now) {
        // A waiting recovery must not find other rules at its end.
        Refusal.WAIT.unless(!account.waitState().isPending());

        // Either change invalidates requests signed under the old settings.
        if (command.action() == SocialAction.BACKUP) own.getRecovery().setBackup(command);
        else own.getRecovery().setTrustees(command, own, now);
    }

    /**
     * @param command The signed switch.
     * @param own The player's home.
     */

    private static void setVisible(SocialCommand command, HomeState own) {
        Refusal.INVALID.unless(command.value().equals("0") || command.value().equals("1"));
        own.setVisible(command.value().equals("1"));
    }
}
