package com.openrac.hub.social;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Every home this hub is primary for, in memory and sealed in the database. Callers hold the
 * store's own lock for anything but a block lookup.
 */

final class HomeStore {
    private final HomeVault vault;
    private final HomeQuota quota;
    private final ForeignRecords foreign;
    private final Map<String, HomeState> homes = Collections.synchronizedMap(new LinkedHashMap<>());
    private final LinkedHashSet<String> undelivered = new LinkedHashSet<>(); // Homes some mirror is behind on.

    /**
     * Loads every record.
     * @param vault Where they are sealed.
     * @param quota What they count towards.
     */

    HomeStore(HomeVault vault, HomeQuota quota) {
        this.vault = vault;
        this.quota = quota;
        foreign = new ForeignRecords(vault, quota);

        vault.load().forEach((slot, text) -> {
            // Other hubs' records share the table.
            if (ForeignRecords.isForeign(slot)) foreign.load(slot, text);
            else {
                quota.add(slot);
                put(slot, HomeState.read(text));
            }
        });
    }

    /**
     * Commits the next revision of every changed home, all or none.
     * @param changes The homes, by identity.
     */

    void commit(Map<String, HomeState> changes) {
        save(changes);
        changes.keySet().forEach(quota::add);
        homes.putAll(changes);
        changes.forEach(this::queue);
    }

    /**
     * Notes that a mirror has the current revision.
     * @param root The identity.
     * @param target The mirror's address.
     */

    void acknowledge(String root, String target) {
        HomeState acknowledged = get(root).copy();

        acknowledged.getPending().remove(target);
        save(Map.of(root, acknowledged));
        put(root, acknowledged);

        // Every mirror is up to date now.
        if (acknowledged.getPending().isEmpty()) undelivered.remove(root);
    }

    /**
     * @param changes The homes, by identity.
     */

    private void save(Map<String, HomeState> changes) {
        Map<String, String> rows = new HashMap<>();

        changes.forEach((root, state) -> rows.put(root, state.serialize()));
        vault.save(rows);
    }

    /**
     * @param root The identity.
     * @param state Its home.
     */

    private void put(String root, HomeState state) {
        homes.put(root, state);
        queue(root, state);
    }

    /**
     * @param root The identity.
     * @param state Its home.
     */

    private void queue(String root, HomeState state) {
        // Only a home some mirror is behind on needs a delivery.
        if (!state.getPending().isEmpty()) undelivered.add(root);
    }

    /**
     * Moves a home to the end of the queue, so one dead mirror never blocks the others.
     * @param root The identity.
     */

    void requeue(String root) {
        undelivered.remove(root);
        queue(root, get(root));
    }

    /**
     * @param root An identity.
     * @return Its home, or null.
     */

    HomeState get(String root) {
        return homes.get(root);
    }

    /**
     * Reads committed homes without waiting for journal or mirror I/O.
     * @param first An identity.
     * @param second Another identity.
     * @return Whether either blocks the other.
     */

    boolean isBlocked(String first, String second) {
        // Guests have no key to block.
        if (first.isEmpty() || second.isEmpty()) return false;

        synchronized (homes) {
            return hasBlock(first, second) || hasBlock(second, first);
        }
    }

    /**
     * @param root An identity.
     * @param other Another identity.
     * @return Whether the first blocks the second.
     */

    private boolean hasBlock(String root, String other) {
        HomeState state = homes.get(root);

        return state != null && state.getBlocks().contains(other);
    }

    /**
     * @param root An identity.
     * @param peer Another identity.
     * @return Whether the peer still counts the first as a friend.
     */

    boolean isMutual(String root, String peer) {
        HomeState state = homes.get(peer);

        return state != null && state.getFriends().containsKey(root) && !state.getBlocks().contains(root);
    }

    /**
     * @param root An identity.
     * @return Its home, or an empty one that is not stored.
     */

    HomeState getOrEmpty(String root) {
        return homes.getOrDefault(root, new HomeState());
    }

    /**
     * @return Every identity with a home here.
     */

    List<String> getRoots() {
        return List.copyOf(homes.keySet());
    }

    /**
     * @return Every home, in the order they were first stored.
     */

    Collection<HomeState> getAll() {
        return homes.values();
    }

    /**
     * @return The leader's home of every clan. Its copy of the clan is every member's.
     */

    List<HomeState> getClanHomes() {
        return homes.entrySet().stream().filter(home -> home.getValue().getClan() != null && home.getValue().getClan().isLeader(home.getKey()))
                .map(Map.Entry::getValue).toList();
    }

    /**
     * @param count The most homes to return.
     * @return The next homes some mirror is behind on.
     */

    List<String> getUndelivered(int count) {
        return undelivered.stream().limit(count).toList();
    }

    /**
     * @return The records kept for other hubs.
     */

    ForeignRecords getForeign() {
        return foreign;
    }

    /**
     * @return What the stored identities count towards.
     */

    HomeQuota getQuota() {
        return quota;
    }
}
