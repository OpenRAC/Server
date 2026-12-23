package com.openrac.hub.accounts.identity;

import com.openrac.identity.Login;
import com.openrac.identity.PlayerKeys;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * The public account state after replaying its signed changes.
 */

public record Profile(String root, long version, long id, Set<String> devices, String name, String claim, String previous,
                      long renamed, long recovered, boolean deleted, RecoveryWait waitState, long created) {
    /** Older checkpoints and portable device certificates carry no registration time. */
    public Profile(String root, long version, long id, Set<String> devices, String name, String claim, String previous,
                   long renamed, long recovered, boolean deleted, RecoveryWait waitState) {
        this(root, version, id, devices, name, claim, previous, renamed, recovered, deleted, waitState, 0);
    }

    /** @return Whether the signed registration is younger than the given duration in seconds. */
    public boolean younger(long at, long seconds) {
        return created > 0 && at - created < seconds;
    }

    static Profile start(Change change) {
        return start(change, 0);
    }


    /**
     * @param change First device certificate.
     * @return The new unnamed account.
     */

    static Profile start(Change change, long now) {
        Change.require(change.action().equals("start") && change.version() == 1 && change.root().equals(change.author()), "owner");
        Change.require(PlayerKeys.valid(change.value()) && !change.root().equals(change.value()), "invalid");

        return new Profile(change.root(), 1, 0, Set.of(change.value()), "", "", "", 0, 0, false, RecoveryWait.empty, now);
    }

    /**
     * @param change Signed request.
     * @param now Hub ordering time.
     * @param account Numeric account for stats.
     * @param hub Ordering authority for verified delayed grants.
     * @param admins Trusted public keys for name removals.
     * @return The next revision. Name conflicts are checked by the log.
     */

    Profile next(Change change, long now, long account, Set<String> admins, String hub) {
        Change.require(!deleted && version + 1 == change.version(), "stale");
        boolean recovery = change.author().equals(root);
        String value = change.value();
        Set<String> keys = new LinkedHashSet<>(devices);
        String display = name;
        String latest = claim;
        String undo = previous;
        long lastRename = renamed;
        long lastRecovery = recovered;
        RecoveryWait pending = waitState;
        boolean removed = false;

        /* Replicas enforce the same delay as the authority. The public log contains
         * the candidate and decision, never backup material or a friendship graph. */
        if (change.action().equals("pending") || change.action().equals("replace")) {
            Change.require(change.author().equals(hub) && PlayerKeys.valid(value) && !root.equals(value)
                    && !keys.contains(value), "owner");
            if (change.action().equals("pending")) pending = pending.begin(value, now);
            else {
                Change.require(pending.finish(now).equals(value), "owner");
                keys = Set.of(value);
                pending = RecoveryWait.empty;
                lastRecovery = now;
            }
        } else if (change.action().equals("cancel") && change.author().equals(hub)) {
            // The ordering hub can veto but cannot nominate a replacement.
            Change.require(value.isEmpty(), "invalid");
            pending = pending.cancel(now);
        } else if (change.action().equals("recover")) {
            Change.require(recovery && PlayerKeys.valid(value) && !root.equals(value), "owner");
            keys = Set.of(value);
            lastRecovery = now;
            // A stronger recovery also vetoes a pending weaker one.
            if (!pending.candidate().isEmpty()) pending = pending.cancel(now);
        } else if (change.action().equals("remove")) {
            // A moderator can force a rename only with a public reason.
            Change.require((hub.equals(change.author()) || admins.contains(change.author())) && !name.isEmpty() && change.text().matches("[ -~]{1,128}") && !change.text().isBlank(), "owner");
            display = "";
            latest = "";
            undo = "";
            lastRename = 0;
        } else {
            // The paper key also works as an emergency veto.
            Change.require(keys.contains(change.author()) || recovery && change.action().equals("cancel"), "owner");
            switch (change.action()) {
                case "claim", "migrate" -> {
                    String next = change.text();

                    boolean returning = renamed > 0 && now < renamed + NameLog.HOLD && next.equals(previous);

                    // Allow one undo without reopening the ordinary rename window.
                    Change.require(!next.equals(name) && (returning || renamed == 0 || now >= renamed + NameLog.HOLD), "cooldown");
                    Change.require(!change.action().equals("migrate") || id == 0, "linked");
                    // Undoing a rename leaves nothing further to undo.
                    undo = returning ? "" : name;
                    // Initial claims leave the first rename available.
                    if (!name.isEmpty() && !returning) lastRename = now;

                    display = next;
                    latest = change.signed();
                }
                // Sixteen devices is the most one account may approve.
                case "link" -> Change.require(PlayerKeys.valid(value) && !root.equals(value) && keys.size() < 16 && keys.add(value), "invalid");
                // A device cannot revoke its own key.
                case "revoke" -> Change.require(!change.author().equals(value) && keys.remove(value), "invalid");
                // A cancel withdraws the waiting recovery candidate.
                case "cancel" -> pending = pending.cancel(now);
                // Deleting clears the name and every device.
                case "delete" -> {
                    removed = true;
                    pending = RecoveryWait.empty;
                    display = "";
                    latest = "";
                    undo = "";
                    keys.clear();
                }
                default -> throw new IllegalArgumentException("invalid");
            }
        }

        return new Profile(root, change.version(), account, Set.copyOf(keys), display, latest, undo, lastRename, lastRecovery, removed, pending, created);
    }

    /**
     * @param proof Verified login proof.
     * @return Whether the device is still authorized.
     */

    public boolean accepts(Login.Proof proof) {
        return !deleted && root.equals(proof.root()) && devices.contains(proof.device());
    }

    /**
     * @return The short public tag in lists.
     */

    public String tag() {
        return root.substring(0, 4).toUpperCase(Locale.ROOT);
    }

    /**
     * @return The name safe for game lists.
     */

    public String display() {
        // Unnamed accounts stay distinct from every possible claimed name.
        return name.isEmpty() ? "Key #" + tag() : name;
    }
}
