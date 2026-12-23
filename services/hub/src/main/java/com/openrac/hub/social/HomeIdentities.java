package com.openrac.hub.social;

import com.openrac.common.utils.logger.Log;
import com.openrac.hub.directory.Change;
import com.openrac.hub.directory.ChangeAction;
import com.openrac.hub.directory.LogEntry;
import com.openrac.hub.directory.NameLog;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.social.model.RecoveryMethod;
import com.openrac.hub.system.constants.DirectoryConstants;

import java.util.function.Supplier;

/**
 * Makes every home follow its identity: a recovery ends the old devices' settings, a deletion takes
 * the home out of everybody else's.
 */

final class HomeIdentities {
    private final HomeStore store;
    private final NameLog log;
    private final Clans clans;
    private final Presence presence;
    private final Supplier<HomeTransaction> transactions;

    /**
     * @param store The homes.
     * @param log The directory's identities.
     * @param clans The clans a deleted player leaves.
     * @param presence Who is online.
     * @param transactions Starts a transaction.
     */

    HomeIdentities(HomeStore store, NameLog log, Clans clans, Presence presence, Supplier<HomeTransaction> transactions) {
        this.store = store;
        this.log = log;
        this.clans = clans;
        this.presence = presence;
        this.transactions = transactions;
    }

    /**
     * The identity journal commits first. After a crash between the two, this reconstructs the missed
     * change from the verified public journal.
     * @param root An identity.
     */

    void reconcile(String root) {
        HomeState state = store.get(root);
        Profile account = log.getProfile(root);

        // Nothing was missed.
        if (state == null || account == null || account.version() == state.getIdentity()) return;

        for (long number = log.getSize(); number > 0; number--) {
            Change change = findChange(log.getEntry(number), root);

            // The newest one the home has not seen decides.
            if (change != null && change.version() > state.getIdentity()) {
                follow(account, change, RecoveryMethod.UNKNOWN);
                return;
            }
        }

        throw new IllegalStateException("Home revision is ahead of the directory.");
    }

    /**
     * @param entry A verified log line, or null before a replica's snapshot.
     * @param root An identity.
     * @return The line's change if it belongs to the identity, else null.
     */

    private static Change findChange(String entry, String root) {
        // Skip the signature check for everybody else's lines.
        if (entry == null || !entry.contains(DirectoryConstants.CHANGE_DOMAIN + ":" + root + ":")) return null;

        Change change = LogEntry.readChange(entry);

        return change.root().equals(root) ? change : null;
    }

    /**
     * Applies a change only after the name journal has it.
     * @param account The identity after the change.
     * @param change The verified change.
     * @param method How a waiting recovery was authorized.
     */

    void follow(Profile account, Change change, RecoveryMethod method) {
        String root = account.root();

        // Most identities never set up a home.
        if (store.get(root) == null) return;

        HomeTransaction transaction = transactions.get();
        HomeState state = transaction.edit(root);

        // Everything else only moves the home's identity revision.
        if (account.deleted()) delete(root, state, change, transaction);
        else if (isRecovery(change.action())) applyRecovery(state, change, method);

        transaction.commit();

        // Friends no longer see the old devices.
        if (account.deleted() || isReplacement(change.action())) presence.clear(root);
        if (account.deleted() || isRecovery(change.action()))
            Log.debug("home identity action=" + change.action().getCode() + " account=" + account.id() + " version=" + account.version());
    }

    /**
     * @param root The deleted identity.
     * @param state Its home.
     * @param change The signed deletion.
     * @param transaction The homes being changed.
     */

    private void delete(String root, HomeState state, Change change, HomeTransaction transaction) {
        for (String other : store.getRoots()) {
            // Only homes that knew the player change.
            if (!HomeLinks.isLinked(store.get(other), root)) continue;

            HomeState peer = transaction.edit(other);

            HomeLinks.removeAll(peer, root);
            peer.getBlocks().remove(root);
        }

        // Its clan goes on under the next member.
        if (state.getClan() != null) clans.remove(transaction, root, state.getClan());

        transaction.replace(root, state.delete(change.signed()));
    }

    /**
     * @param state The home.
     * @param change The signed recovery decision.
     * @param method How a waiting recovery was authorized.
     */

    private static void applyRecovery(HomeState state, Change change, RecoveryMethod method) {
        state.setDecision(change.signed());

        // Only successful verification reaches a pending decision.
        if (change.action() == ChangeAction.PENDING) state.setRecoveryMethod(method);

        // The old devices' settings may be the thief's.
        if (isReplacement(change.action())) state.resetRecovery();
    }

    /**
     * @param action A change's action.
     * @return Whether it replaced every device.
     */

    private static boolean isReplacement(ChangeAction action) {
        return action == ChangeAction.RECOVER || action == ChangeAction.REPLACE;
    }

    /**
     * @param action A change's action.
     * @return Whether it is part of a recovery.
     */

    private static boolean isRecovery(ChangeAction action) {
        return isReplacement(action) || action == ChangeAction.PENDING || action == ChangeAction.CANCEL;
    }
}
