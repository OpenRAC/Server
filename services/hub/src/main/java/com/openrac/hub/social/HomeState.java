package com.openrac.hub.social;

import com.google.gson.Gson;

import com.openrac.hub.model.Refusal;
import com.openrac.hub.social.model.Clan;
import com.openrac.hub.social.model.ClanChallenge;
import com.openrac.hub.social.model.Friendship;
import com.openrac.hub.social.model.RecoveryMethod;
import com.openrac.hub.system.constants.SocialConstants;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The primary hub's mutable state for one account. Its JSON is what the vault seals, so the fields
 * keep their names, types and order. None is final, since Gson fills them.
 */

final class HomeState {
    private static final Gson json = SocialJson.gson;

    private long revision;
    private long identity; // The identity revision it follows.
    private String decision = ""; // The last signed recovery decision.
    private RecoveryMethod recoveryMethod = RecoveryMethod.UNKNOWN;
    private String profile = ""; // The signed list of homes.
    private List<String> homes = List.of(); // This hub first, then the mirrors.
    private Set<String> pending = new LinkedHashSet<>(); // Mirrors that are behind.
    private AddressBook blob = AddressBook.empty;
    private Recovery recovery = new Recovery();
    private Map<String, Friendship> friends = new LinkedHashMap<>();
    private Map<String, String> carried = new LinkedHashMap<>(); // Friends from another home, and its hub.
    private Set<String> imported = new LinkedHashSet<>(); // Old friendships already taken over.
    private Set<String> blocks = new LinkedHashSet<>();
    private Inbox inbox = new Inbox();
    private boolean visible;
    private transient long nextInvitation; // On the steady timer, so never stored.
    private Clan clan;
    private String tag = "";
    private Map<String, Long> outgoing = new LinkedHashMap<>(); // Friend requests, and when they expire.
    private Map<String, String> approval = new LinkedHashMap<>(); // Certificates behind received requests.
    private Map<String, Long> invited = new LinkedHashMap<>(); // Clan invitations, and when they expire.
    private Map<String, ClanChallenge> challenges = new LinkedHashMap<>(); // By the other leader.

    /**
     * @param text A stored home.
     * @return Its state.
     */

    static HomeState read(String text) {
        return json.fromJson(text, HomeState.class);
    }

    /**
     * @return A copy to change, so a refused change leaves no trace.
     */

    HomeState copy() {
        HomeState copy = read(serialize());

        copy.nextInvitation = nextInvitation;

        return copy;
    }

    /**
     * Steps to the next revision.
     * @param identity The identity revision it follows.
     */

    void advance(long identity) {
        revision++;
        this.identity = identity;
        queueMirrors();
    }

    /**
     * Continues the revisions of a home that moved here.
     * @param revision The revision the paper key signed for.
     */

    void continueFrom(long revision) {
        this.revision = revision - 1;
        visible = false;
    }

    /**
     * Owes every current mirror a delivery.
     */

    void queueMirrors() {
        pending.addAll(getMirrors(homes));
    }

    /**
     * Uses this player's next invitation slot. Only a committed change spends it.
     * @param now The steady timer, in milliseconds.
     */

    void takeInvitationSlot(long now) {
        Refusal.QUOTA.unless(now >= nextInvitation);
        nextInvitation = now + SocialConstants.INVITATION_INTERVAL_MS;
    }

    /**
     * @param root The identity to block.
     */

    void block(String root) {
        Refusal.QUOTA.unless(blocks.size() < SocialConstants.MAX_BLOCKS && blocks.add(root));
    }

    /**
     * Forgets the clan and its tag.
     */

    void leaveClan() {
        clan = null;
        tag = "";
    }

    /**
     * @param clan The clan's current publication.
     */

    void joinClan(Clan clan) {
        this.clan = clan;
    }

    /**
     * Starts over after a recovery: the old devices set up what is gone.
     */

    void resetRecovery() {
        recovery = new Recovery();
        visible = false;
    }

    /**
     * @param decision The signed deletion.
     * @return An empty home that still tells its mirrors.
     */

    HomeState delete(String decision) {
        HomeState deleted = new HomeState();

        deleted.revision = revision;
        deleted.pending.addAll(pending);
        deleted.pending.addAll(getMirrors(homes));
        deleted.decision = decision;

        return deleted;
    }

    /**
     * @param homes A player's ordered homes.
     * @return All but the first.
     */

    static List<String> getMirrors(List<String> homes) {
        return homes.isEmpty() ? List.of() : homes.subList(1, homes.size());
    }

    /**
     * @return The home's revision.
     */

    long getRevision() {
        return revision;
    }

    /**
     * @return The identity revision it follows.
     */

    long getIdentity() {
        return identity;
    }

    /**
     * @return The last signed recovery decision, or empty.
     */

    String getDecision() {
        return decision;
    }

    /**
     * @return How the last recovery was authorized.
     */

    RecoveryMethod getRecoveryMethod() {
        return recoveryMethod;
    }

    /**
     * @return The signed list of homes, or empty.
     */

    String getProfile() {
        return profile;
    }

    /**
     * @return This hub, then the mirrors.
     */

    List<String> getHomes() {
        return homes;
    }

    /**
     * @return The mirrors that are behind.
     */

    Set<String> getPending() {
        return pending;
    }

    /**
     * @return The launcher's encrypted lists.
     */

    AddressBook getAddressBook() {
        return blob;
    }

    /**
     * @return The recovery settings.
     */

    Recovery getRecovery() {
        return recovery;
    }

    /**
     * @return Every friendship, by the friend's key.
     */

    Map<String, Friendship> getFriends() {
        return friends;
    }

    /**
     * @return The hub each friendship from another home was made at.
     */

    Map<String, String> getCarried() {
        return carried;
    }

    /**
     * @return Old friendships already taken over.
     */

    Set<String> getImported() {
        return imported;
    }

    /**
     * @return Every blocked identity.
     */

    Set<String> getBlocks() {
        return blocks;
    }

    /**
     * @return The received invitations.
     */

    Inbox getInbox() {
        return inbox;
    }

    /**
     * @return The clan, or null.
     */

    Clan getClan() {
        return clan;
    }

    /**
     * @return The clan tag, or empty.
     */

    String getTag() {
        return tag;
    }

    /**
     * @return Sent friend requests, and when they expire.
     */

    Map<String, Long> getOutgoing() {
        return outgoing;
    }

    /**
     * @return The certificates behind received friend requests.
     */

    Map<String, String> getApprovals() {
        return approval;
    }

    /**
     * @return Sent clan invitations, and when they expire.
     */

    Map<String, Long> getInvited() {
        return invited;
    }

    /**
     * @return Open clan challenges, by the other leader.
     */

    Map<String, ClanChallenge> getChallenges() {
        return challenges;
    }

    /**
     * @return Whether friends see this player online.
     */

    boolean isVisible() {
        return visible;
    }

    /**
     * Notes a signed recovery decision.
     * @param decision The signed change.
     */

    void setDecision(String decision) {
        this.decision = decision;
    }

    /**
     * @param recoveryMethod How a waiting recovery was authorized.
     */

    void setRecoveryMethod(RecoveryMethod recoveryMethod) {
        this.recoveryMethod = recoveryMethod;
    }

    /**
     * Moves to other homes. The old mirrors hear of it too.
     * @param profile The signed list.
     * @param homes The list.
     */

    void setHomes(String profile, List<String> homes) {
        queueMirrors();
        this.homes = homes;
        this.profile = profile;
    }

    /**
     * @param book The launcher's encrypted lists.
     */

    void setAddressBook(AddressBook book) {
        blob = book;
    }

    /**
     * @param visible Whether friends see this player online.
     */

    void setVisible(boolean visible) {
        this.visible = visible;
    }

    /**
     * @param tag The clan tag, or empty.
     */

    void setTag(String tag) {
        this.tag = tag;
    }

    /**
     * @return The stored home.
     */

    String serialize() {
        return json.toJson(this);
    }
}
