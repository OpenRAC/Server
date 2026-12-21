package com.openrac.server.results;

import com.google.gson.Gson;
import org.h2.mvstore.MVMap;
import org.h2.mvstore.MVStore;

import com.openrac.hub.accounts.identity.Profile;
import com.openrac.hub.indexer.Rankings;
import com.openrac.hub.stats.StatsStore.LadderPage;
import com.openrac.hub.stats.StatsStore.Position;
import com.openrac.results.SignedResult;
import com.openrac.results.SignedResult.Match;
import com.openrac.server.NameReplica;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * One MVStore commit publishes the signed bytes, changed rankings and all outstanding copies.
 * Receipt loss leaves a retry, never a second result. Account zero is the hub destination.
 */
public final class RankingStore implements AutoCloseable, Rankings.Source {
    private static final Gson JSON = new Gson();
    private final MVStore db;
    private final MVMap<String, byte[]> matches;
    private final MVMap<String, String> pending;
    private final MVMap<Long, String> ranks;
    private final MVMap<Long, Boolean> deleted;
    private final MVMap<String, Boolean> removed;
    private Rankings projection;

    public RankingStore(Path path) {
        try {
            Files.createDirectories(path.toAbsolutePath().getParent());
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot open rankings", failure);
        }
        db = new MVStore.Builder().fileName(path.toString()).autoCommitDisabled().open();
        matches = db.openMap("results");
        pending = db.openMap("outbox");
        ranks = db.openMap("rankings");
        deleted = db.openMap("deleted");
        removed = db.openMap("removed");
        rebuild();
        commit();
    }

    public synchronized SignedResult result(UUID id) {
        byte[] bytes = matches.get(id.toString());
        return bytes == null ? null : SignedResult.read(bytes);
    }

    public synchronized Rankings.Rank rank(long account) {
        return JSON.fromJson(ranks.get(account), Rankings.Rank.class);
    }

    public synchronized LadderPage page(int index, boolean descending, int start, int count) {
        return projection.page(index, descending, start, count, root -> {
            Profile profile = NameReplica.current().profile(root);
            return profile == null ? "Player" : profile.display();
        });
    }

    public synchronized Position position(long account, int index, boolean descending) {
        return projection.position(account, index, descending);
    }

    private void commit() {
        db.commit();
        db.sync();
    }

    private void rebuild() {
        List<Match> history = new ArrayList<>();
        for (byte[] bytes : matches.values()) {
            SignedResult result = SignedResult.read(bytes);
            if (!result.verified()) throw new IllegalStateException("Invalid stored result");
            history.add(result.match());
        }
        projection = Rankings.rebuild(history);
        ranks.clear();
        projection.snapshot().forEach((account, rank) -> ranks.put(account, JSON.toJson(rank)));
    }

    public synchronized boolean save(SignedResult result) {
        Match match = result.match();
        String id = match.id().toString();
        if (removed.containsKey(id) || matches.containsKey(id)
                || match.roster().stream().anyMatch(row -> deleted.containsKey(row.seat().account()))) return false;
        if (!result.verified() || !match.plausible(System.currentTimeMillis())) throw new IllegalArgumentException("invalid result");
        try {
            matches.put(id, result.bytes());
            pending.put("0/" + result.signature(), id);
            for (SignedResult.Row row : match.roster())
                if (row.seat().account() > 0) pending.put(row.seat().account() + "/" + result.signature(), id);
            if (projection.ordered(match)) {
                Set<Long> changed = projection.append(match);
                for (long account : changed) ranks.put(account, JSON.toJson(projection.get(account)));
            } else rebuild();
            commit();
            return true;
        } catch (RuntimeException failure) {
            db.rollback();
            rebuild();
            throw failure;
        }
    }

    /** Walk the destination's key range so an unreachable hub cannot starve player copies. */
    public synchronized List<SignedResult> pending(long account, String after, int limit) {
        String prefix = account + "/";
        String next = pending.higherKey(prefix + after);
        List<SignedResult> batch = new ArrayList<>();
        while (next != null && next.startsWith(prefix) && batch.size() < limit) {
            batch.add(SignedResult.read(matches.get(pending.get(next))));
            next = pending.higherKey(next);
        }
        return batch;
    }

    public synchronized void acknowledge(long account, String signature) {
        if (pending.remove(account + "/" + signature) != null) commit();
    }

    /** Redaction would invalidate a shared envelope. Remove every affected match and recompute. */
    public synchronized void delete(long account) {
        if (account <= 0 || deleted.putIfAbsent(account, true) != null) return;
        for (String id : new ArrayList<>(matches.keySet())) {
            Match match = SignedResult.read(matches.get(id)).match();
            if (match.roster().stream().noneMatch(row -> row.seat().account() == account)) continue;
            removed.put(id, true);
            matches.remove(id);
        }
        for (String key : new ArrayList<>(pending.keySet()))
            if (removed.containsKey(pending.get(key))) pending.remove(key);
        rebuild();
        commit();
    }

    @Override
    public synchronized void close() {
        db.close();
    }
}
