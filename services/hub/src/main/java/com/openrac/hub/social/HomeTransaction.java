package com.openrac.hub.social;

import com.openrac.hub.directory.NameLog;
import com.openrac.hub.model.Refusal;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Collects all affected homes for one atomic write. It edits copies, so a refusal halfway leaves
 * every home as it was.
 */

final class HomeTransaction {
    private final HomeStore store;
    private final NameLog log;
    private final LongSupplier ticks;
    private final Map<String, HomeState> changes = new LinkedHashMap<>();

    /**
     * @param store The homes.
     * @param log The directory's identities.
     * @param ticks A steady timer in milliseconds.
     */

    HomeTransaction(HomeStore store, NameLog log, LongSupplier ticks) {
        this.store = store;
        this.log = log;
        this.ticks = ticks;
    }

    /**
     * @param root An identity.
     * @return Its home, to change.
     */

    HomeState edit(String root) {
        return changes.computeIfAbsent(root, ignored -> {
            HomeState current = store.get(root);

            // A first write creates the home.
            return current == null ? new HomeState() : current.copy();
        });
    }

    /**
     * @param root An identity.
     * @param state What becomes of its home.
     */

    void replace(String root, HomeState state) {
        changes.put(root, state);
    }

    /**
     * Uses a player's next invitation slot, unless the transaction fails.
     * @param sender The home that sends an invitation.
     */

    void takeInvitationSlot(HomeState sender) {
        sender.takeInvitationSlot(ticks.getAsLong());
    }

    /**
     * Stores every changed home as its next revision.
     */

    void commit() {
        Refusal.QUOTA.unless(store.getQuota().hasRoom(changes.keySet()));
        changes.forEach((root, state) -> state.advance(log.getProfile(root).version()));
        store.commit(changes);
    }
}
