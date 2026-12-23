package com.openrac.hub.home;

import com.openrac.hub.accounts.identity.NameLog;
import com.openrac.hub.accounts.identity.Profile;
import com.openrac.identity.PlayerKeys;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Only the ordering hub writes the pending and replace events. The restricted
 * signer can request a wait, never log in, veto it or sign a device certificate.
 */
public final class Recovery {
    static final long MIN_AGE = 30L * 86400;
    long policy;
    String backup = "";
    List<String> trustees = List.of();

    void configure(ProfileStore.Command command, ProfileStore.State state, long now) {
        String value = command.value();
        if (command.action().equals("backup")) {
            /* Public recovery key, fixed Argon2id v19 parameters, salt, nonce and sealed 32-byte seed. */
            ProfileStore.require(value.isEmpty() || value.matches("[0-9a-f]{64},argon2id,19,65536,3,4,[0-9a-f]{32},[0-9a-f]{48},[0-9a-f]{96}"), "invalid");
            ProfileStore.require(value.isEmpty() || !value.startsWith(command.root()) && !value.startsWith(command.author()), "owner");
            backup = value;
        } else {
            List<String> friends = value.isEmpty() ? List.of() : List.of(value.split(",", -1));
            ProfileStore.require(friends.isEmpty() || friends.size() == 5 && new HashSet<>(friends).size() == 5, "quorum");
            for (String friend : friends) ProfileStore.require(eligible(state, friend, now), "quorum");
            trustees = friends;
        }
        policy = command.version();
    }

    private static boolean eligible(ProfileStore.State state, String root, long now) {
        ProfileStore.Pair pair = state.friends.get(root);
        return !state.carried.containsKey(root) && pair != null && !pair.invite().isEmpty() && now >= pair.since() + MIN_AGE;
    }

    /**
     * The candidate proves possession independently. All approvals cover the exact
     * identity revision, recovery configuration, new device, deadline and method.
     */
    String verify(String[] f, Profile account, ProfileStore.State state, NameLog log, long now) {
        ProfileStore.require(f.length == 9 && f[0].equals("openrac-recovery-v1") && f[1].equals(account.root())
                && f[2].equals(Long.toString(account.version())) && f[3].equals(Long.toString(policy)), "stale");
        String candidate = f[4];
        ProfileStore.require(PlayerKeys.valid(candidate) && log.owner(candidate).isEmpty() && !candidate.equals(account.root())
                && f[5].matches("[0-9]{1,12}"), "owner");
        long deadline = Long.parseLong(f[5]);
        ProfileStore.require(deadline > now && deadline <= now + 86400, "expired");
        String body = String.join("|", java.util.Arrays.copyOf(f, 7));
        ProfileStore.require(PlayerKeys.verify(candidate, body, f[7]), "owner");
        if (f[6].equals("password")) {
            ProfileStore.require(!backup.isEmpty() && !backup.startsWith(candidate)
                    && PlayerKeys.verify(backup.substring(0, 64), body, f[8]), "owner");
        } else {
            ProfileStore.require(f[6].equals("friends") && trustees.size() == 5, "quorum");
            Set<String> votes = new HashSet<>();
            String[] approvals = f[8].split(",", -1);
            ProfileStore.require(approvals.length == 3, "quorum");
            for (String approval : approvals) {
                ProfileStore.require(approval.length() == 192, "quorum");
                String signer = approval.substring(0, 64);
                String friend = log.owner(signer);
                ProfileStore.require(trustees.contains(friend) && eligible(state, friend, now) && votes.add(friend)
                        && PlayerKeys.verify(signer, body, approval.substring(64)), "quorum");
            }
        }
        account.waitState().begin(candidate, now);
        return candidate;
    }

    static String finish(String[] f, Profile account, long now) {
        ProfileStore.require(f.length == 5 && f[0].equals("openrac-finish-v1") && f[1].equals(account.root())
                && f[2].equals(Long.toString(account.version())), "stale");
        String candidate = account.waitState().finish(now);
        ProfileStore.require(candidate.equals(f[3]) && PlayerKeys.verify(candidate, String.join("|", java.util.Arrays.copyOf(f, 4)), f[4]), "owner");
        return candidate;
    }
}
