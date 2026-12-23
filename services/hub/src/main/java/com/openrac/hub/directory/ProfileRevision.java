package com.openrac.hub.directory;

import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.system.constants.DirectoryConstants;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Works out what a signed change makes of a profile. The hub, its replicas and the archive tool all
 * run the same rules, recovery delays included. Name conflicts are checked by the log.
 */

final class ProfileRevision {
    private final Profile before;
    private final Change change;
    private final long now;

    private Set<String> devices;
    private String name;
    private String claim;
    private String previous;
    private long renamed;
    private long recovered;
    private boolean deleted;
    private RecoveryWait waitState;

    /**
     * Starts from the current state.
     * @param before The profile's last revision.
     * @param change The signed request.
     * @param now The hub's ordering time.
     */

    ProfileRevision(Profile before, Change change, long now) {
        this.before = before;
        this.change = change;
        this.now = now;

        devices = new LinkedHashSet<>(before.devices());
        name = before.name();
        claim = before.claim();
        previous = before.previous();
        renamed = before.renamed();
        recovered = before.recovered();
        waitState = before.waitState();
    }

    /**
     * Applies the change.
     * @param account The numeric account for stats.
     * @param hub The ordering authority, which alone grants delayed recoveries.
     * @param administrators Keys that may take a name away.
     * @return The next revision.
     */

    Profile apply(long account, String hub, Set<String> administrators) {
        Refusal.STALE.unless(!before.deleted() && before.version() + 1 == change.version());
        boolean ordered = change.author().equals(hub);

        switch (change.action()) {
            case PENDING, REPLACE -> applyDelayedRecovery(ordered);
            case RECOVER -> recover();
            case REMOVE -> removeName(ordered || administrators.contains(change.author()));
            case CANCEL -> cancelRecovery(ordered);
            default -> applyOwnChange();
        }

        return new Profile(before.root(), change.version(), account, Set.copyOf(devices), name, claim, previous, renamed, recovered, deleted,
                waitState, before.created());
    }

    /**
     * The public log contains the candidate and the decision, never backup material or friends.
     * @param ordered Whether the hub itself signed the change.
     */

    private void applyDelayedRecovery(boolean ordered) {
        Refusal.OWNER.unless(ordered && isNewDevice() && !devices.contains(change.value()));

        // The wait starts here, and only its end replaces the devices.
        if (change.action() == ChangeAction.PENDING) {
            waitState = waitState.begin(change.value(), now);
            return;
        }

        Refusal.OWNER.unless(waitState.finish(now).equals(change.value()));
        replaceDevices();
        waitState = RecoveryWait.empty;
    }

    /**
     * Replaces every device with one the paper key signed for.
     */

    private void recover() {
        Refusal.OWNER.unless(isPaperKey() && isNewDevice());
        replaceDevices();

        // A stronger recovery also vetoes a pending weaker one.
        if (waitState.isPending()) waitState = waitState.cancel(now);
    }

    /**
     * Forces a rename, with a public reason.
     * @param permitted Whether a moderator signed the change.
     */

    private void removeName(boolean permitted) {
        Refusal.OWNER.unless(permitted && !name.isEmpty() && change.getText().matches("[ -~]{1,128}") && !change.getText().isBlank());

        clearName();
        renamed = 0;
    }

    /**
     * Vetoes the waiting recovery.
     * @param ordered Whether the hub itself signed the change.
     */

    private void cancelRecovery(boolean ordered) {
        // The ordering hub can veto but cannot nominate a replacement.
        if (ordered) Refusal.INVALID.unless(change.value().isEmpty());
        // The paper key also works as an emergency veto.
        else Refusal.OWNER.unless(devices.contains(change.author()) || isPaperKey());

        waitState = waitState.cancel(now);
    }

    /**
     * Applies what only a current device may ask for.
     */

    private void applyOwnChange() {
        Refusal.OWNER.unless(devices.contains(change.author()));

        switch (change.action()) {
            case CLAIM, MIGRATE -> takeName(change.getText());
            case LINK -> Refusal.INVALID.unless(isNewDevice() && devices.size() < DirectoryConstants.MAX_DEVICES && devices.add(change.value()));
            // A device cannot revoke its own key.
            case REVOKE -> Refusal.INVALID.unless(!change.author().equals(change.value()) && devices.remove(change.value()));
            case DELETE -> delete();
            default -> throw Refusal.INVALID.create();
        }
    }

    /**
     * Allows one undo of a rename without reopening the ordinary rename window.
     * @param next The claimed name.
     */

    private void takeName(String next) {
        long window = renamed + DirectoryConstants.NAME_HOLD_SECONDS;
        boolean returning = renamed > 0 && now < window && next.equals(previous);

        Refusal.COOLDOWN.unless(!next.equals(name) && (returning || renamed == 0 || now >= window));
        Refusal.LINKED.unless(change.action() != ChangeAction.MIGRATE || before.id() == 0);

        // Undoing a rename leaves nothing further to undo.
        previous = returning ? "" : name;

        // Initial claims leave the first rename available.
        if (!name.isEmpty() && !returning) renamed = now;

        name = next;
        claim = change.signed();
    }

    /**
     * Ends the identity: its name, every device and any waiting recovery.
     */

    private void delete() {
        deleted = true;
        waitState = RecoveryWait.empty;
        clearName();
        devices.clear();
    }

    /**
     * Leaves the profile without a name, or one to go back to.
     */

    private void clearName() {
        name = "";
        claim = "";
        previous = "";
    }

    /**
     * Makes the change's device the only one.
     */

    private void replaceDevices() {
        devices = Set.of(change.value());
        recovered = now;
    }

    /**
     * @return Whether the change names a well-formed key other than the paper key.
     */

    private boolean isNewDevice() {
        return PlayerKeys.isValid(change.value()) && !before.root().equals(change.value());
    }

    /**
     * @return Whether the paper key signed the change.
     */

    private boolean isPaperKey() {
        return change.author().equals(before.root());
    }
}
