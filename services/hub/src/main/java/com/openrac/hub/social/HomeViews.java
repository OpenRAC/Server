package com.openrac.hub.social;

import com.openrac.common.system.constants.AccountConstants;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.hub.controllers.RankingController;
import com.openrac.hub.directory.NameLog;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.directory.RecoveryWait;
import com.openrac.hub.social.model.AccountInfo;
import com.openrac.hub.social.model.Activity;
import com.openrac.hub.social.model.Clan;
import com.openrac.hub.social.model.ClanMatch;
import com.openrac.hub.social.model.HomeDetails;
import com.openrac.hub.social.model.HomeView;
import com.openrac.hub.social.model.Note;
import com.openrac.hub.social.model.Person;
import com.openrac.hub.social.model.PublicClan;
import com.openrac.hub.social.model.Roster;
import com.openrac.hub.system.constants.SocialConstants;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes what a launcher may see of a home: its owner's own view, and the public account lookup.
 */

final class HomeViews {
    private final HomeStore store;
    private final NameLog log;
    private final Presence presence;
    private final ServerKey key;

    /**
     * @param store The homes.
     * @param log The directory's identities.
     * @param presence Who is online.
     * @param key The hub's identity, named in every lookup.
     */

    HomeViews(HomeStore store, NameLog log, Presence presence, ServerKey key) {
        this.store = store;
        this.log = log;
        this.presence = presence;
        this.key = key;
    }

    /**
     * @param state A home.
     * @param now Epoch second.
     * @return Its owner's view.
     */

    String createView(HomeState state, long now) {
        List<Person> friends = new ArrayList<>();

        state.getFriends().forEach((root, friendship) -> {
            // A carried friend's presence belongs to its own home.
            boolean visible = !state.getCarried().containsKey(root);

            friends.add(createPerson(root, friendship.since(), visible, now));
        });

        List<Person> blocks = state.getBlocks().stream().map(this::createPerson).toList();
        List<Note> inbox = state.getInbox().getAll().stream().filter(message -> message.expires() > now)
                .map(message -> new Note(createPerson(message.from()), message.getId(), message.kind(), message.text(), message.expires())).toList();

        return SocialJson.write(new HomeView(state.getRevision(), state.getAddressBook().version(), PlayerKeys.hash(state.getAddressBook().signed()),
                state.isVisible(), friends, blocks, inbox, state.getRecovery().getTrustees(), createRoster(state, now), state.getPending().size()));
    }

    /**
     * @param state A member's home.
     * @param now Epoch second.
     * @return Its clan, or null.
     */

    private Roster createRoster(HomeState state, long now) {
        Clan clan = state.getClan();

        // Most players are in no clan.
        if (clan == null) return null;

        List<Person> members = clan.members().stream().map(this::createPerson).toList();

        return new Roster(clan.id(), clan.name(), clan.leader(), members, createPeople(state.getInvited(), now), clan.messageId(), clan.message(),
                createMatches(state, now));
    }

    /**
     * @param state A leader's home.
     * @param now Epoch second.
     * @return Its open challenges.
     */

    private List<ClanMatch> createMatches(HomeState state, long now) {
        List<ClanMatch> matches = new ArrayList<>();

        state.getChallenges().forEach((leader, challenge) -> {
            // Expired challenges go with the next change.
            if (challenge.expires() <= now) return;

            Clan opponent = store.get(leader).getClan();

            // The other leader handed over or left since.
            if (opponent != null && opponent.isLeader(leader)) matches.add(new ClanMatch(challenge, describe(opponent)));
        });

        return matches;
    }

    /**
     * @param root The home's owner.
     * @param account The owner's identity.
     * @param state The home.
     * @param now Epoch second.
     * @return The columns the view has no room for.
     */

    String createDetails(String root, Profile account, HomeState state, long now) {
        Map<String, Activity> activity = new LinkedHashMap<>();
        Map<String, String> proofs = new LinkedHashMap<>();

        state.getFriends().forEach((friend, friendship) -> {
            // Only a friendship both homes know of shares presence.
            activity.put(friend, store.isMutual(root, friend) ? presence.get(friend, now) : Activity.create(0, "Offline"));

            // The launcher fetches each proof it does not have yet.
            proofs.put(friend, friendship.isPortable() ? PlayerKeys.hash(friendship.invite()) : "legacy");
        });

        return SocialJson.write(new HomeDetails(state.getRevision(), createPeople(state.getOutgoing(), now), account.devices(), activity, proofs,
                state.getTag(), state.getCarried()));
    }

    /**
     * @param account An identity.
     * @param now Epoch second.
     * @return Its public state and recovery status.
     */

    String createInfo(Profile account, long now) {
        HomeState state = store.getOrEmpty(account.root());
        RecoveryWait wait = account.waitState();

        return SocialJson.write(new AccountInfo(account.root(), account.getDisplayName(), account.id(), account.version(), state.getRevision(),
                state.getRecovery().getPolicy(), wait.candidate(), wait.ready(), wait.blocked(), account.recovered(), state.getRecovery().getBackup(),
                key.publicKey(), now, state.getProfile(), getFeatures()));
    }

    /**
     * @param clan A clan.
     * @return What everybody may know of it.
     */

    PublicClan describe(Clan clan) {
        Profile leader = log.find(clan.leader());

        return new PublicClan(clan.id(), clan.name(), leader.id(), leader.getDisplayName());
    }

    /**
     * @param sent Open requests or invitations, and when they expire.
     * @param now Epoch second.
     * @return Whom they went to.
     */

    private List<Person> createPeople(Map<String, Long> sent, long now) {
        return sent.entrySet().stream().filter(entry -> entry.getValue() > now).map(entry -> createPerson(entry.getKey())).toList();
    }

    /**
     * @param root A player who is not a friend, or not listed as one.
     * @return Its entry, without presence.
     */

    private Person createPerson(String root) {
        return createPerson(root, 0, false, 0);
    }

    /**
     * @param root A player.
     * @param since When the friendship began, or 0.
     * @param visible Whether the friendship shows presence.
     * @param now Epoch second.
     * @return Its entry.
     */

    private Person createPerson(String root, long since, boolean visible, long now) {
        // Guests and players of other hubs have only their key.
        if (log.getProfile(root) == null) {
            String prefix = since == 0 ? "Guest #" : AccountConstants.UNNAMED_PREFIX;

            return new Person(root, prefix + root.substring(0, AccountConstants.TAG_LENGTH), 0, since, false);
        }

        Profile account = log.find(root);

        return new Person(root, account.getDisplayName(), account.id(), since, visible && since > 0 && presence.isOnline(root, now));
    }

    /**
     * @return What this hub offers, as the launcher's feature bits.
     */

    private static int getFeatures() {
        // Ranking needs the operator's issuers.
        return SocialConstants.FEATURES | (RankingController.isActive() ? SocialConstants.FEATURE_RESULTS : 0);
    }
}
