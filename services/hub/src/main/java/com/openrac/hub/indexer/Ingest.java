package com.openrac.hub.indexer;

import com.openrac.hub.accounts.identity.Profile;
import com.openrac.hub.database.Sql;
import com.openrac.hub.stats.StatsStore.LadderPage;
import com.openrac.hub.stats.StatsStore.Position;
import com.openrac.net.packets.Opcodes.Receipt;
import com.openrac.results.SignedResult;
import com.openrac.results.SignedResult.Match;
import com.openrac.results.SignedResult.Row;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Single writer for a hub. SQL commits before a receipt leaves the service. Both registered
 * servers and players use the same validation, UUID namespace and deletion journal.
 */
public final class Ingest implements Rankings.Source {
    private static volatile Ingest current;
    private final Sql sql;
    private final TrustPolicy trust;
    private final Function<String, Profile> profiles;
    private final Map<UUID, SignedResult> records = new HashMap<>();
    private final Map<UUID, Map<String, Delivery>> receipts = new HashMap<>();
    private final Set<UUID> removed = new HashSet<>();
    private final Set<Long> deleted = new HashSet<>();
    private final Map<UUID, Integer> masks = new HashMap<>();

    /** @return The fixed age masks for website projections, including zero for mature opponents. */
    public synchronized Map<UUID, Integer> weights() {
        return Map.copyOf(masks);
    }

    /** Load the original admission masks without changing historical results. */
    public static Map<UUID, Integer> weights(Sql sql) {
        Map<UUID, Integer> result = new HashMap<>();
        for (Map.Entry<UUID, Integer> row : sql.queryAll("SELECT match_id, young_slots FROM result_weights",
                rs -> Map.entry(rs.getObject(1, UUID.class), rs.getInt(2)))) result.put(row.getKey(), row.getValue());
        return result;
    }

    private Rankings rankings = new Rankings();

    /** @return The active hub index, if the service has started. */

    public static Ingest current() {
        return current;
    }

    /**
     * Binds the result handlers to the running hub.
     * @param ingest Active index or null on shutdown.
     */

    public static void install(Ingest ingest) {
        current = ingest;
    }

    /**
     * Rebuilds the index from accepted results and tombstones.
     * @param sql Hub store, or null in memory.
     * @param trust Accepted issuer history.
     * @param profiles Current verified directory lookup.
     */

    public Ingest(Sql sql, TrustPolicy trust, Function<String, Profile> profiles) {
        this.sql = sql;
        this.trust = trust;
        this.profiles = profiles;
        if (sql == null) return;
        masks.putAll(weights(sql));
        removed.addAll(sql.queryAll("SELECT match_id FROM result_tombstones", r -> r.getObject(1, UUID.class)));
        deleted.addAll(sql.queryAll("SELECT account_id FROM result_deletions", r -> r.getLong(1)));
        for (SignedResult result : sql.queryAll("SELECT envelope FROM signed_results", r -> SignedResult.read(r.getBytes(1)))) {
            records.put(result.match().id(), result);
            for (Row row : result.match().roster()) {
                if (row.seat().account() == 0) continue;
                Profile profile = profiles.apply(row.seat().root());
                if (profile != null && profile.deleted()) deleted.add(profile.id());
            }
        }
        /* Recover if a process stopped after committing a directory deletion but before its notification. */
        purge();
    }

    private Receipt check(SignedResult result, long now) {
        Match match = result.match();
        if (!trust.permits(match)) return Receipt.UNTRUSTED;
        if (!match.plausible(now) || !result.verified()) return Receipt.REJECTED;
        if (removed.contains(match.id())) return Receipt.DELETED;
        for (Row row : match.roster()) {
            if (row.seat().account() == 0) continue;
            if (deleted.contains(row.seat().account())) return Receipt.DELETED;
            Profile profile = profiles.apply(row.seat().root());
            if (profile == null || profile.id() != row.seat().account() || !profile.root().equals(row.seat().root())) return Receipt.REJECTED;
            if (profile.deleted()) return Receipt.DELETED;
        }
        return Receipt.STORED;
    }

    /** A nonzero uploader must own a participating account on this hub. */
    public synchronized Receipt accept(byte[] bytes, long uploader, long now) {
        SignedResult result;
        try {
            result = SignedResult.read(bytes);
        } catch (IllegalArgumentException malformed) {
            return Receipt.REJECTED;
        }
        Match m = result.match();
        if (uploader != 0 && m.roster().stream().noneMatch(row -> row.seat().account() == uploader)) return Receipt.REJECTED;
        Receipt validation = check(result, now);
        if (validation != Receipt.STORED) return validation;
        SignedResult prior = records.get(m.id());
        if (prior != null) {
            // Competing signatures never overwrite the original index entry.
            Receipt status = prior.equals(result) ? Receipt.DUPLICATE : Receipt.CONFLICT;
            record(sql, result, uploader, status, now);
            return status;
        }


        int mask = Rankings.youngSlots(m, profiles);
        masks.put(m.id(), mask);
        records.put(m.id(), result);
        try {
            boolean ordered = rankings.ordered(m);
            Set<Long> changes = ordered ? rankings.append(m, mask) : null;
            if (!ordered) rebuildMemory();
            if (sql != null) sql.transaction(tx -> {
                tx.update("INSERT INTO signed_results (match_id, issuer, ended_ms, envelope) VALUES (?, ?, ?, ?)",
                        m.id(), m.issuer(), m.end(), bytes);
                tx.update("INSERT INTO result_weights (match_id, young_slots) VALUES (?, ?)", m.id(), mask);
                persist(tx, changes);
                record(tx, result, uploader, Receipt.STORED, now);
            });
            // In-memory hubs use the same receipt projection without SQL.
            else record(null, result, uploader, Receipt.STORED, now);
        } catch (RuntimeException failure) {
            masks.remove(m.id());
            records.remove(m.id());
            rebuildMemory();
            throw failure;
        }
        return Receipt.STORED;
    }

    /**
     * Removes shared results and records a deletion floor.
     * @param account Deleted account id.
     */

    public synchronized void delete(long account) {
        if (account <= 0) return;
        deleted.add(account);
        purge();
    }

    /**
     * @param tx Index transaction or null for the in-memory hub.
     * @param result Validated envelope.
     * @param uploader Zero for server delivery.
     * @param status Index decision.
     * @param now Hub receipt time in milliseconds.
     */

    private void record(Sql tx, SignedResult result, long uploader, Receipt status, long now) {
        UUID id = result.match().id();
        String issuer = result.match().issuer();
        // Preserve the route without identifying the forwarding player.
        String source = uploader == 0 ? "SERVER" : "PLAYER";
        if (tx == null) {
            Map<String, Delivery> log = receipts.computeIfAbsent(id, ignored -> new HashMap<>());
            String key = source + status + result.signature();
            Delivery next = new Delivery(source, status, issuer, result.signature(), now, now, 1);
            log.merge(key, next, (old, update) -> new Delivery(source, status, issuer, result.signature(), old.first(), now, old.count() + 1));
            return;
        }

        tx.update("""
                INSERT INTO result_receipts VALUES (?, ?, ?, ?, ?, ?, ?, 1)
                ON CONFLICT (match_id, source, status, signature) DO UPDATE
                SET deliveries = result_receipts.deliveries + 1, last_ms = EXCLUDED.last_ms
                """, id, source, status.name(), issuer, result.signature(), now, now);
    }

    /**
     * @param id Stored match.
     * @return Receipt counters for a co-located memory API.
     */

    public synchronized List<Delivery> deliveries(UUID id) {
        return List.copyOf(receipts.getOrDefault(id, Map.of()).values());
    }

    private void purge() {
        records.values().removeIf(result -> {
            Match match = result.match();
            if (match.roster().stream().noneMatch(row -> deleted.contains(row.seat().account()))) return false;
            masks.remove(match.id());
            receipts.remove(match.id());
            removed.add(match.id());
            return true;
        });
        rebuildMemory();
        if (sql != null) sql.transaction(tx -> {
            for (long id : deleted) tx.update("INSERT INTO result_deletions VALUES (?) ON CONFLICT DO NOTHING", id);
            for (UUID id : removed) {
                tx.update("INSERT INTO result_tombstones VALUES (?) ON CONFLICT DO NOTHING", id);
                tx.update("DELETE FROM signed_results WHERE match_id = ?", id);
            }
            persist(tx, null);
        });
    }

    private void persist(Sql tx, Set<Long> changes) {
        if (changes == null) {
            tx.update("DELETE FROM verified_rankings");
            changes = rankings.snapshot().keySet();
        }
        for (long account : changes) {
            Rankings.Rank rank = rankings.get(account);
            tx.update("""
                    INSERT INTO verified_rankings VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (account_id) DO UPDATE SET points=EXCLUDED.points, games=EXCLUDED.games, wins=EXCLUDED.wins,
                    kills=EXCLUDED.kills, deaths=EXCLUDED.deaths, suicides=EXCLUDED.suicides,
                    partials=EXCLUDED.partials, played_ms=EXCLUDED.played_ms
                    """, account, rank.points(), rank.games(), rank.wins(), rank.kills(), rank.deaths(), rank.suicides(), rank.partials(), rank.played());
        }
    }

    /** Rechecks key history, every signature and every identity after a trust policy change. */
    public synchronized void rebuild() {
        rebuildMemory();
        if (sql != null) sql.transaction(tx -> persist(tx, null));
    }

    private void rebuildMemory() {
        long now = System.currentTimeMillis();
        rankings = Rankings.rebuild(records.values().stream().filter(r -> check(r, now) == Receipt.STORED).map(SignedResult::match).toList(),
                match -> masks.get(match.id()));
    }

    /**
     * @param id Region-issued match identifier.
     * @return The indexed envelope while its participants remain in the directory.
     */

    public synchronized SignedResult result(UUID id) {
        return records.get(id);
    }

    /** @return A snapshot of the retained signed envelopes. */

    public synchronized List<SignedResult> results() {
        return List.copyOf(records.values());
    }

    /**
     * @param account Hub account id.
     * @return The verified totals for an account.
     */

    public synchronized Rankings.Rank rank(long account) {
        return rankings.get(account);
    }

    /**
     * @param index Statistic column.
     * @param descending Whether larger values rank first.
     * @param start First requested position.
     * @param count Maximum rows.
     * @return One page of the verified ladder.
     */

    public synchronized LadderPage page(int index, boolean descending, int start, int count) {
        return rankings.page(index, descending, start, count, key -> profiles.apply(key).display());
    }

    /**
     * @param account Hub account id.
     * @param index Statistic column.
     * @param descending Whether larger values rank first.
     * @return The position and population of the verified ladder.
     */

    public synchronized Position position(long account, int index, boolean descending) {
        return rankings.position(account, index, descending);
    }

    /** Only verified submissions can acquire a receipt linked to a match. */

    public record Delivery(String source, Receipt status, String issuer, String signature, long first, long last, long count) {}
}
