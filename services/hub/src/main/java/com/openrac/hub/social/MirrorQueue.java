package com.openrac.hub.social;

import com.openrac.common.net.packets.model.social.MirrorSummary;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.logger.Log;
import com.openrac.hub.directory.NameLog;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.social.model.MirrorDelivery;
import com.openrac.hub.system.constants.MirrorConstants;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Delivers changed homes to their mirrors. It locks the homes only around short sections, so a
 * delivery in flight never holds up a login or a veto.
 */

final class MirrorQueue {
    private final HomeStore store;
    private final NameLog log;
    private final ServerKey key;
    private final MirrorSettings settings;
    private final Map<String, MirrorHealth> health = new HashMap<>(); // By address.
    private final AtomicBoolean delivering = new AtomicBoolean();

    /**
     * @param store The homes, and the lock that guards them.
     * @param log The directory's identities.
     * @param key The key that signs every image.
     * @param settings The mirrors this hub delivers to.
     */

    MirrorQueue(HomeStore store, NameLog log, ServerKey key, MirrorSettings settings) {
        this.store = store;
        this.log = log;
        this.key = key;
        this.settings = settings;
    }

    /**
     * Delivers the next batch, unless the last one is still on its way.
     */

    void deliver() {
        // A slow mirror can outlast the schedule.
        if (!delivering.compareAndSet(false, true)) return;

        try {
            for (String root : getBatch())
                for (MirrorDelivery delivery : prepare(root)) send(delivery);
        } finally {
            delivering.set(false);
        }
    }

    /**
     * @return The next homes to deliver.
     */

    private List<String> getBatch() {
        synchronized (store) {
            return store.getUndelivered(MirrorConstants.BATCH);
        }
    }

    /**
     * Signs a home for each mirror that is behind.
     * @param root The identity.
     * @return The deliveries.
     */

    private List<MirrorDelivery> prepare(String root) {
        synchronized (store) {
            HomeState state = store.get(root);
            Profile account = log.getProfile(root);

            store.requeue(root);

            /* The public journal can advance just before the home follows it under
             * this lock. Never sign two images at the same social revision. */
            if (account.version() != state.getIdentity()) return List.of();

            return state.getPending().stream().filter(settings.destinations()::contains)
                    .map(target -> MirrorImages.create(key, account, state, target)).toList();
        }
    }

    /**
     * @param delivery The image and its destination.
     */

    private void send(MirrorDelivery delivery) {
        try {
            MirrorClient.deliver(delivery);

            synchronized (store) {
                record(delivery, true);

                // A home that changed meanwhile goes out again.
                if (store.get(delivery.root()).getRevision() == delivery.revision()) store.acknowledge(delivery.root(), delivery.target());
            }
        } catch (IOException | RuntimeException exception) {
            synchronized (store) {
                record(delivery, false);
            }

            Log.debug("home mirror retry revision=" + delivery.revision());
        }
    }

    /**
     * @param delivery The finished delivery.
     * @param delivered Whether the mirror acknowledged it.
     */

    private void record(MirrorDelivery delivery, boolean delivered) {
        health.computeIfAbsent(delivery.target(), ignored -> new MirrorHealth()).record(delivered);
    }

    /**
     * @param offset How many mirrors to skip.
     * @param limit The most to return.
     * @return Counts per mirror, without addresses or account assignments.
     */

    List<MirrorSummary> getSummaries(int offset, int limit) {
        Map<String, Integer> pending = new TreeMap<>();

        settings.destinations().forEach(target -> pending.put(target, 0));
        store.getAll().forEach(state -> state.getPending().forEach(target -> pending.merge(target, 1, Integer::sum)));

        return pending.entrySet().stream().skip(offset).limit(limit).map(entry -> health.getOrDefault(entry.getKey(), new MirrorHealth())
                .createSummary(entry.getKey(), settings.destinations().contains(entry.getKey()), entry.getValue())).toList();
    }
}
