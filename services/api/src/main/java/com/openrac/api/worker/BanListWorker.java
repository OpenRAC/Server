package com.openrac.api.worker;

import com.openrac.api.database.Storage;
import com.openrac.api.service.network.PolicyService;
import com.openrac.common.database.audit.AuditDao;
import com.openrac.common.database.audit.AuditRow;
import com.openrac.common.database.banlists.SubscriptionRow;
import com.openrac.common.database.staff.StaffDao;
import com.openrac.common.moderation.BanListFetcher;
import com.openrac.common.moderation.BanListSubscriptions;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.logger.Log;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

/**
 * Downloads the ban lists this network follows. A slow publisher holds up nothing but its own list.
 */

public final class BanListWorker implements AutoCloseable {
    private static final Set<String> successes = Set.of("UPDATED", "UNCHANGED");
    private static final String UPDATED = "UPDATED";

    private final Set<String> fetching = ConcurrentHashMap.newKeySet(); // The issuers being asked right now.
    private final BanListFetcher client = new BanListFetcher();
    private final Storage storage;
    private final PolicyService policy;

    /**
     * @param storage Holds the lists.
     * @param policy Told when a list changed.
     */

    public BanListWorker(Storage storage, PolicyService policy) {
        this.storage = storage;
        this.policy = policy;
    }

    /**
     * Ends the downloads. Close this before the database.
     */

    @Override
    public void close() {
        client.close();
    }

    /**
     * Starts every download that is due.
     * @param workers Runs them. Each may block for long.
     */

    public void poll(Executor workers) {
        try {
            for (String issuer : new BanListSubscriptions(storage.getSql()).findDue(System.currentTimeMillis()))
                if (fetching.add(issuer)) workers.execute(() -> fetch(issuer));
        } catch (RuntimeException unavailable) {
            // An exception would end the schedule for good.
            Log.warning("BAN_LIST_POLL result=UNAVAILABLE.");
        }
    }

    /**
     * Stores what a publisher answered, unless the list was removed or got a new key meanwhile.
     * @param source The list as it was when the download began.
     * @param response The answer.
     */

    public void finish(SubscriptionRow source, BanListFetcher.Response response) {
        String result = storage.getSql().compute(sql -> {
            new StaffDao(sql).lock();
            BanListSubscriptions lists = new BanListSubscriptions(sql);
            String outcome = lists.finish(source, response, System.currentTimeMillis());
            if (outcome == null) return null;

            SubscriptionRow current = lists.find(source.issuer());
            String revision = "serial=" + current.serial();
            // The next edition replaces this one, so name it exactly.
            if (outcome.equals(UPDATED)) revision += " sha256=" + PlayerKeys.hash(current.document());
            new AuditDao(sql).insert(new AuditRow("SYSTEM", "BAN_LIST_FETCH", source.issuer(), revision, outcome, "LOCAL"));
            return outcome;
        });
        if (result == null) return;

        String message = "BAN_LIST_FETCH issuer=" + source.issuer() + " result=" + result + ".";
        if (successes.contains(result)) Log.info(message);
        else Log.warning(message);

        policy.requestRefresh();
    }

    /**
     * Downloads one list without holding a connection.
     * @param issuer Its publisher.
     */

    private void fetch(String issuer) {
        try {
            SubscriptionRow source = new BanListSubscriptions(storage.getSql()).find(issuer);
            // It may be gone since the poll found it.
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
}
