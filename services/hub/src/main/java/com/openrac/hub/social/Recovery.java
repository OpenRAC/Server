package com.openrac.hub.social;

import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.hub.directory.NameLog;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.social.model.Friendship;
import com.openrac.hub.social.model.RecoveryMethod;
import com.openrac.hub.social.model.SocialCommand;
import com.openrac.hub.system.constants.RecoveryConstants;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * How one player gets back in without the paper key: a password backup, or trusted friends. Its JSON
 * is part of the stored home.
 */

final class Recovery {
    private long policy; // The home revision that last changed these settings.
    private String backup = "";
    private List<String> trustees = List.of();

    /**
     * Ends all trust once one trustee is no longer a friend.
     * @param root The former friend.
     * @param revision The home revision that forgets it.
     */

    void removeTrustee(String root, long revision) {
        // Four trustees left would silently weaken the quorum.
        if (!trustees.contains(root)) return;

        trustees = List.of();
        policy = revision;
    }

    /**
     * Verifies a new device's request. The candidate proves possession independently, and every
     * approval covers the exact identity revision, settings, device, deadline and method.
     * @param request The signed request.
     * @param account The identity it wants back into.
     * @param state The identity's home.
     * @param log The directory's identities.
     * @param now Epoch second.
     */

    void verify(RecoveryRequest request, Profile account, HomeState state, NameLog log, long now) {
        String candidate = request.candidate();

        Refusal.STALE.unless(request.isFor(account) && request.policy().equals(Long.toString(policy)));
        Refusal.OWNER.unless(PlayerKeys.isValid(candidate) && log.getOwner(candidate).isEmpty() && !candidate.equals(account.root())
                && request.deadline().matches("[0-9]{1,12}"));
        long deadline = Long.parseLong(request.deadline());

        Refusal.EXPIRED.unless(deadline > now && deadline <= now + RecoveryConstants.REQUEST_SECONDS);
        Refusal.OWNER.unless(PlayerKeys.verify(candidate, request.body(), request.signature()));

        // The backup's own key signs, which only the password opens.
        if (request.method() == RecoveryMethod.PASSWORD)
            Refusal.OWNER.unless(!backup.isEmpty() && !backup.startsWith(candidate)
                    && PlayerKeys.verify(backup.substring(0, RecoveryConstants.KEY_LENGTH), request.body(), request.approvals()));
        else requireQuorum(request, state, log, now);

        // An active veto, or another candidate, still stops it here.
        account.waitState().begin(candidate, now);
    }

    /**
     * @param request The signed request.
     * @param state The identity's home.
     * @param log The directory's identities.
     * @param now Epoch second.
     */

    private void requireQuorum(RecoveryRequest request, HomeState state, NameLog log, long now) {
        Refusal.QUORUM.unless(request.method() == RecoveryMethod.TRUSTEES && trustees.size() == RecoveryConstants.TRUSTEES);
        String[] approvals = request.approvals().split(",", -1);
        Set<String> votes = new HashSet<>();

        Refusal.QUORUM.unless(approvals.length == RecoveryConstants.QUORUM);

        for (String approval : approvals) {
            Refusal.QUORUM.unless(approval.length() == RecoveryConstants.APPROVAL_LENGTH);
            String signer = approval.substring(0, RecoveryConstants.KEY_LENGTH);
            String friend = log.getOwner(signer);

            Refusal.QUORUM.unless(trustees.contains(friend) && isTrustworthy(state, friend, now) && votes.add(friend)
                    && PlayerKeys.verify(signer, request.body(), approval.substring(RecoveryConstants.KEY_LENGTH)));
        }
    }

    /**
     * @param state A home.
     * @param root One of its friends.
     * @param now Epoch second.
     * @return Whether the friendship is provable, local and old enough to vouch.
     */

    private static boolean isTrustworthy(HomeState state, String root, long now) {
        Friendship friendship = state.getFriends().get(root);

        return !state.getCarried().containsKey(root) && friendship != null && friendship.isPortable()
                && now >= friendship.since() + RecoveryConstants.MIN_FRIEND_SECONDS;
    }

    /**
     * @return The home revision that last changed these settings.
     */

    long getPolicy() {
        return policy;
    }

    /**
     * @return The sealed password backup, or empty.
     */

    String getBackup() {
        return backup;
    }

    /**
     * @return The friends who can vouch.
     */

    List<String> getTrustees() {
        return trustees;
    }

    /**
     * Replaces the password backup.
     * @param command The signed command, empty to remove it.
     */

    void setBackup(SocialCommand command) {
        String value = command.value();

        Refusal.INVALID.unless(value.isEmpty() || value.matches(RecoveryConstants.BACKUP_PATTERN));

        // One secret must not both log in and recover.
        Refusal.OWNER.unless(value.isEmpty() || !value.startsWith(command.root()) && !value.startsWith(command.author()));

        backup = value;
        policy = command.version();
    }

    /**
     * Replaces the friends who can vouch.
     * @param command The signed command, empty to remove them.
     * @param state The home they must be friends of.
     * @param now Epoch second.
     */

    void setTrustees(SocialCommand command, HomeState state, long now) {
        List<String> friends = command.value().isEmpty() ? List.of() : List.of(command.value().split(",", -1));

        Refusal.QUORUM.unless(friends.isEmpty() || friends.size() == RecoveryConstants.TRUSTEES && Set.copyOf(friends).size() == friends.size());

        for (String friend : friends) Refusal.QUORUM.unless(isTrustworthy(state, friend, now));

        trustees = friends;
        policy = command.version();
    }
}
