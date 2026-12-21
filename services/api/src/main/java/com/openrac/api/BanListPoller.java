package com.openrac.api;

import com.openrac.hub.moderation.banlist.ListFetcher;
import com.openrac.hub.moderation.banlist.SubscriptionStore;
import com.openrac.hub.moderation.banlist.SubscriptionStore.Subscription;
import com.openrac.identity.PlayerKeys;
import com.openrac.utils.logger.Log;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

/** Isolate slow publishers from each other, HTTP requests, SQL locks and the telemetry poll. */

final class BanListPoller implements AutoCloseable {
    private final Set<String> fetching = ConcurrentHashMap.newKeySet();
    private final ListFetcher client = new ListFetcher();
    private final Storage storage;
    private final Dashboard dashboard;

    BanListPoller(Storage storage, Dashboard dashboard) {
        this.storage = storage;
        this.dashboard = dashboard;
    }

    /** Close remaining HTTP connections before the SQL pool. */

    @Override
    public void close() {
        client.close();
    }

    void poll(Executor workers) {
        try {
            for (String issuer : new SubscriptionStore(storage.sql).due(System.currentTimeMillis()))
                if (fetching.add(issuer)) workers.execute(() -> fetch(issuer));
        } catch (RuntimeException unavailable) {
            // Scheduled tasks stop permanently on uncaught exceptions.
            Log.warning("BAN_LIST_POLL result=UNAVAILABLE.");
        }
    }

    /** Fetch outside the mutation lock. A concurrent removal or rotation invalidates the response. */

    private void fetch(String issuer) {
        try {
            Subscription source = new SubscriptionStore(storage.sql).find(issuer);
            if (source == null || source.outcome().equals("REVOKED")) return;

            finish(source, client.fetch(source));
        } catch (InterruptedException stopping) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException unavailable) {
            Log.warning("BAN_LIST_FETCH issuer=" + issuer + " result=UNAVAILABLE.");
        } finally {
            fetching.remove(issuer);
        }
    }

    void finish(Subscription source, ListFetcher.Response response) {
        String[] result = new String[1];
        storage.sql.transaction(tx -> {
            Operators.lock(tx);
            SubscriptionStore store = new SubscriptionStore(tx);
            result[0] = store.finish(source, response, System.currentTimeMillis());
            if (result[0] == null) return;

            Subscription current = store.find(source.issuer());
            String revision = "serial=" + current.serial();
            // Keep the accepted revision identifiable after the next replacement.
            if (result[0].equals("UPDATED")) revision += " sha256=" + PlayerKeys.hash(current.document());
            Operators.audit(tx, "SYSTEM", "BAN_LIST_FETCH", source.issuer(), revision, result[0], "LOCAL");
        });
        if (result[0] == null) return;

        String message = "BAN_LIST_FETCH issuer=" + source.issuer() + " result=" + result[0] + ".";
        if (result[0].equals("UPDATED") || result[0].equals("UNCHANGED")) Log.info(message);
        else Log.warning(message);

        dashboard.policyChanged();
    }
}
