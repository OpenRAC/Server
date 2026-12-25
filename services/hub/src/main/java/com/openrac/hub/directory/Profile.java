package com.openrac.hub.directory;

import com.openrac.common.system.constants.AccountConstants;
import com.openrac.common.utils.auth.LoginProof;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.hub.model.Refusal;

import java.util.Locale;
import java.util.Set;

/**
 * The public account state after replaying its signed changes. Its JSON is in every replica and
 * checkpoint, so the components keep their names and order.
 * @param root The identity's paper key, which never signs in.
 * @param version The last change's revision.
 * @param id The numeric account, 0 until it has a name.
 * @param devices The keys that may sign in.
 * @param name The current name, or empty.
 * @param claim The signed change that took it.
 * @param previous The name a rename may still go back to.
 * @param renamed When it last changed its name.
 * @param recovered When its devices were last replaced.
 * @param deleted Whether its owner deleted it.
 * @param waitState The recovery that is waiting, or was vetoed.
 * @param created When it registered, 0 when unknown.
 */

public record Profile(String root, long version, long id, Set<String> devices, String name, String claim, String previous,
                      long renamed, long recovered, boolean deleted, RecoveryWait waitState, long created) {
    /**
     * Older checkpoints and portable device certificates carry no registration time.
     * @param root The identity's paper key.
     * @param version The last change's revision.
     * @param id The numeric account.
     * @param devices The keys that may sign in.
     * @param name The current name, or empty.
     * @param claim The signed change that took it.
     * @param previous The name a rename may still go back to.
     * @param renamed When it last changed its name.
     * @param recovered When its devices were last replaced.
     * @param deleted Whether its owner deleted it.
     * @param waitState The recovery that is waiting, or was vetoed.
     */

    public Profile(String root, long version, long id, Set<String> devices, String name, String claim, String previous,
                   long renamed, long recovered, boolean deleted, RecoveryWait waitState) {
        this(root, version, id, devices, name, claim, previous, renamed, recovered, deleted, waitState, 0);
    }

    /**
     * @param change First device certificate.
     * @param now When it registered, 0 when unknown.
     * @return The new unnamed account.
     */

    static Profile start(Change change, long now) {
        Refusal.OWNER.unless(change.action() == ChangeAction.START && change.version() == 1 && change.root().equals(change.author()));
        Refusal.INVALID.unless(PlayerKeys.isValid(change.value()) && !change.root().equals(change.value()));

        return new Profile(change.root(), 1, 0, Set.of(change.value()), "", "", "", 0, 0, false, RecoveryWait.empty, now);
    }

    /**
     * @param proof Verified login proof.
     * @return Whether the device is still authorized.
     */

    boolean isAuthorized(LoginProof.Proof proof) {
        return !deleted && root.equals(proof.root()) && devices.contains(proof.device());
    }

    /**
     * @param at The time to compare with, in epoch seconds.
     * @param seconds A duration.
     * @return Whether the signed registration is younger than that.
     */

    public boolean isYounger(long at, long seconds) {
        return created > 0 && at - created < seconds;
    }

    /**
     * @return The short public tag in lists.
     */

    public String getTag() {
        return root.substring(0, 4).toUpperCase(Locale.ROOT);
    }

    /**
     * @return The name safe for game lists.
     */

    public String getDisplayName() {
        // Unnamed accounts stay distinct from every possible claimed name.
        return name.isEmpty() ? AccountConstants.UNNAMED_PREFIX + getTag() : name;
    }
}
