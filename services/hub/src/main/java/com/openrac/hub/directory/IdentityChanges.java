package com.openrac.hub.directory;

import com.openrac.common.database.identity.IdentityRow;
import com.openrac.common.net.packets.model.moderation.Roles;
import com.openrac.common.net.packets.model.policy.ServerPolicy;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.hub.controllers.LoginController;
import com.openrac.hub.controllers.PolicyController;
import com.openrac.hub.controllers.RankingController;
import com.openrac.hub.controllers.ReplicaController;
import com.openrac.hub.database.HubStorage;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.social.SocialHomes;
import com.openrac.hub.social.model.RecoveryMethod;

/**
 * Checks a signed identity change against everything the hub knows, commits it, and tells whoever
 * depends on it. It only runs under the directory's lock.
 */

final class IdentityChanges {
    private final HubStorage storage;
    private final ServerKey key;
    private final NameLog log;
    private final NameReservations reservations;
    private final DevicePairings pairings;
    private final MigrationGuard migrations;
    private final SocialHomes homes;

    /**
     * @param storage The hub's accounts.
     * @param key The hub's ordering key.
     * @param log The signed log.
     * @param reservations The names without a key.
     * @param pairings The devices waiting for approval.
     * @param homes The social homes that follow an identity.
     */

    IdentityChanges(HubStorage storage, ServerKey key, NameLog log, NameReservations reservations, DevicePairings pairings, SocialHomes homes) {
        this.storage = storage;
        this.key = key;
        this.log = log;
        this.reservations = reservations;
        this.pairings = pairings;
        this.homes = homes;
        this.migrations = new MigrationGuard(storage);
    }

    /**
     * Applies a player's own change.
     * @param change Verified public instruction.
     * @param password Legacy or website migration credential.
     * @param now Authoritative epoch second.
     * @return Committed profile.
     */

    Profile apply(Change change, String password, long now) {
        return apply(change, password, now, RecoveryMethod.UNKNOWN);
    }

    /**
     * Signs and applies a decision the hub makes itself.
     * @param root Affected identity.
     * @param action The decision.
     * @param value Its argument: a verified replacement, a reason, or empty.
     * @param method The verified recovery method, kept only in the sealed home.
     * @param now Authoritative epoch second.
     */

    void order(String root, ChangeAction action, String value, RecoveryMethod method, long now) {
        apply(Change.sign(key, root, log.getProfile(root).version() + 1, action, value), "", now, method);
    }

    /**
     * @param change Verified public instruction.
     * @param password Legacy or website migration credential.
     * @param now Authoritative epoch second.
     * @param method The verified recovery method.
     * @return Committed profile.
     */

    private Profile apply(Change change, String password, long now, RecoveryMethod method) {
        Profile before = log.getProfile(change.root());

        /* Complete an interrupted home transaction before the next identity
         * event can supersede the corresponding policy change or veto. */
        if (before != null) homes.reconcile(change.root());

        AccountBinding binding = prepare(change, before, password, now);
        Profile after = commit(change, binding, now);

        // Only committed changes consume the pairing or legacy reservation.
        if (change.action() == ChangeAction.LINK) pairings.close(change.value());
        if (change.action() == ChangeAction.MIGRATE) reservations.release(change.getText());

        announce(after, change, method, now);

        return after;
    }

    /**
     * Checks what the log itself cannot know.
     * @param change Verified public instruction.
     * @param before The current profile, or null.
     * @param password Legacy or website migration credential.
     * @param now Authoritative epoch second.
     * @return The account the change belongs to.
     */

    private AccountBinding prepare(Change change, Profile before, String password, long now) {
        // A first claim has no account id yet.
        long account = before == null ? 0 : before.id();

        return switch (change.action()) {
            case START -> {
                requireSignups();
                yield new AccountBinding(account);
            }
            // An approval must match a recent request from that exact device.
            case LINK -> {
                pairings.require(change.value(), now);
                yield new AccountBinding(account);
            }
            case DELETE -> {
                requireNoRole(account);
                yield new AccountBinding(account);
            }
            case MIGRATE -> migrations.verify(change, before, password, now);
            case CLAIM -> new AccountBinding(prepareClaim(change, account, now));
            default -> new AccountBinding(account);
        };
    }

    /**
     * A claim must pass the same name checks as the launcher's lookup.
     * @param change The claim.
     * @param account The profile's account, or 0.
     * @param now Authoritative epoch second.
     * @return The account to use. Renames keep the original ladder and career.
     */

    private long prepareClaim(Change change, long account, long now) {
        // Existing accounts may rename while signups pause.
        if (account == 0) requireSignups();

        reservations.getStatus(change.getText(), change.root(), now).requireFree();

        return account == 0 ? storage.getAccounts().allocateId() : account;
    }

    /**
     * Orders and stores the change.
     * @param change Verified public instruction.
     * @param binding The account it belongs to.
     * @param now Authoritative epoch second.
     * @return Committed profile.
     */

    private Profile commit(Change change, AccountBinding binding, long now) {
        // A legacy login cannot issue another token during conversion.
        synchronized (storage) {
            Profile after = log.append(change, binding.account(), now, key, (profile, entry) -> {
                // The hub's own decisions cost the player nothing.
                if (!change.author().equals(key.publicKey())) homes.getLimits().takeWrite(change.root(), now);

                storage.getIdentities().insert(createRow(profile), log.getSize() + 1, entry, binding.credential());
            });

            // Any previous stats grants were for an older revision.
            if (binding.account() != 0 && change.action() != ChangeAction.LINK && change.action() != ChangeAction.CLAIM)
                LoginController.invalidate(binding.account());

            return after;
        }
    }

    /**
     * Tells everything that follows an identity.
     * @param after Committed profile.
     * @param change The change that led to it.
     * @param method The verified recovery method.
     * @param now Authoritative epoch second.
     */

    private void announce(Profile after, Change change, RecoveryMethod method, long now) {
        // Never hold the name log's monitor while rebuilding the index.
        if (after.deleted()) RankingController.deleteAccount(after.id());

        ReplicaController.announceChange();
        homes.follow(after, change, method);

        // Old friendships become portable once both sides have a key.
        if (change.action() == ChangeAction.MIGRATE) homes.importFriendships(storage.getFriendships().findBound(), now);
    }

    /**
     * Existing accounts retain recovery and device management while signups pause.
     */

    private static void requireSignups() {
        Refusal.BUSY.unless(PolicyController.getPolicy().settings().signupsOpen());
    }

    /**
     * @param account An account its owner wants to delete.
     */

    private void requireNoRole(long account) {
        // A shared database checks the staff tables while it deletes.
        if (!storage.isVolatile()) return;

        ServerPolicy policy = PolicyController.getPolicy();

        Refusal.OWNER.unless(policy.role(account) == Roles.PLAYER && policy.protection(account) == Roles.PLAYER);
    }

    /**
     * @param profile A verified profile.
     * @return What the accounts table shows of it.
     */

    static IdentityRow createRow(Profile profile) {
        return new IdentityRow(profile.id(), profile.root(), profile.getDisplayName(), profile.deleted());
    }
}
