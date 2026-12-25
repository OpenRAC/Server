package com.openrac.server.database;

import com.google.gson.Gson;
import org.h2.mvstore.MVMap;
import org.h2.mvstore.MVStore;

import com.openrac.common.database.stats.LadderPage;
import com.openrac.common.database.stats.LadderPosition;
import com.openrac.common.model.results.Match;
import com.openrac.common.model.results.RosterEntry;
import com.openrac.common.model.results.SignedResult;
import com.openrac.common.ranking.Rank;
import com.openrac.common.ranking.RankingSource;
import com.openrac.common.ranking.Rankings;
import com.openrac.common.system.constants.AccountConstants;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.ranking.ResultIndex;
import com.openrac.server.game.session.NameReplica;
import com.openrac.server.system.constants.MatchConstants;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;

/**
 * This server's signed results, the ranking they add up to, and the copies nobody confirmed yet.
 * One commit writes all three, so a lost receipt leaves a retry and never a second result.
 */

public final class RankingStore implements AutoCloseable, RankingSource {
    private static final Gson gson = new Gson();

    private final Function<String, Profile> profiles;
    private final MVStore store;

    private final MVMap<String, byte[]> results; // Signed, by match id.
    private final MVMap<String, Integer> youngSlots; // Which players had new keys then, by match id.
    private final MVMap<String, String> waiting; // Match ids, by account and signature.
    private final MVMap<Long, String> ranks; // In JSON, by account.
    private final MVMap<Long, Boolean> deleted; // Accounts the directory deleted.
    private final MVMap<String, Boolean> removed; // Matches that named one of them.

    private Rankings rankings;

    /**
     * Opens the store with the names of the server's own directory.
     * @param path The store's file.
     */

    public RankingStore(Path path) {
        this(path, root -> NameReplica.getLog().getProfile(root));
    }

    /**
     * Opens the store and works the ranking out again.
     * @param path The store's file.
     * @param profiles Finds a player by its key, or null.
     */

    public RankingStore(Path path, Function<String, Profile> profiles) {
        this.profiles = profiles;

        try {
            Files.createDirectories(path.toAbsolutePath().getParent());
        } catch (IOException exception) {
            throw new IllegalStateException("Cannot open rankings", exception);
        }

        store = new MVStore.Builder().fileName(path.toString()).autoCommitDisabled().open();

        // The names are in every existing file.
        youngSlots = store.openMap("youngSlots");
        results = store.openMap("results");
        waiting = store.openMap("outbox");
        ranks = store.openMap("rankings");
        deleted = store.openMap("deleted");
        removed = store.openMap("removed");

        rebuild();
        commit();
    }

    /**
     * Closes the store. Everything in it is on disk already.
     */

    @Override
    public synchronized void close() {
        store.close();
    }

    /**
     * Finds an account's totals.
     * @param account The account.
     * @return The totals, or null before its first result.
     */

    @Override
    public synchronized Rank getRank(long account) {
        return gson.fromJson(ranks.get(account), Rank.class);
    }

    /**
     * Reads a page of the ladder.
     * @param index The column to sort by.
     * @param descending Whether larger values rank first.
     * @param start The first position, from 1.
     * @param count The most rows.
     * @return The page, with the names players have now.
     */

    @Override
    public synchronized LadderPage getPage(int index, boolean descending, int start, int count) {
        return rankings.getPage(index, descending, start, count, this::getName);
    }

    /**
     * Finds an account's place in the ladder.
     * @param account The account.
     * @param index The column to sort by.
     * @param descending Whether larger values rank first.
     * @return The position, and how many accounts there are.
     */

    @Override
    public synchronized LadderPosition getPosition(long account, int index, boolean descending) {
        return rankings.getPosition(account, index, descending);
    }

    /**
     * Stores a result, with a copy waiting for the hub and each player with an account.
     * @param result The signed match.
     * @return Whether it is new, and names nobody who was deleted.
     */

    public synchronized boolean save(SignedResult result) {
        Match match = result.match();
        String id = match.id().toString();

        // A deleted player must not come back with an old result.
        if (removed.containsKey(id) || results.containsKey(id) || match.roster().stream().anyMatch(this::isDeleted)) return false;
        // Only a signed match that could have happened is ranked.
        if (!result.isVerified() || !match.isPlausible(System.currentTimeMillis())) throw new IllegalArgumentException("invalid result");

        try {
            int mask = ResultIndex.getYoungSlots(match, profiles);

            youngSlots.put(id, mask);
            results.put(id, result.serialize());
            queueCopies(result, id);
            addToRanking(match, mask);
            commit();

            return true;
        } catch (RuntimeException exception) {
            // Neither the file nor the ranking may keep half of it.
            store.rollback();
            rebuild();

            throw exception;
        }
    }

    /**
     * Removes the copy a receiver confirmed.
     * @param account The player's account, or 0 for the hub.
     * @param signature The copy's signature.
     */

    public synchronized void acknowledge(long account, String signature) {
        // A repeated receipt changes nothing.
        if (waiting.remove(getKey(account, signature)) != null) commit();
    }

    /**
     * Removes every match an account played. Blanking its name would break the shared signature,
     * so the ranking goes on without those matches.
     * @param account The deleted account.
     */

    public synchronized void delete(long account) {
        // The directory names each one again after a reconnect.
        if (account <= 0 || deleted.putIfAbsent(account, true) != null) return;

        for (String id : new ArrayList<>(results.keySet())) {
            Match match = SignedResult.read(results.get(id)).match();

            // Matches of others stay.
            if (match.roster().stream().noneMatch(row -> row.seat().account() == account)) continue;

            removed.put(id, true);
            results.remove(id);
            youngSlots.remove(id);
        }

        for (String key : new ArrayList<>(waiting.keySet()))
            // A removed result is no longer delivered.
            if (removed.containsKey(waiting.get(key))) waiting.remove(key);

        rebuild();
        commit();
    }

    /**
     * Leaves a copy for the hub and each player with an account.
     * @param result The signed match.
     * @param id The match's id.
     */

    private void queueCopies(SignedResult result, String id) {
        waiting.put(getKey(MatchConstants.HUB_ACCOUNT, result.signature()), id);

        for (RosterEntry row : result.match().roster()) {
            long account = row.seat().account();

            // Guests have nowhere to get it later.
            if (account > 0) waiting.put(getKey(account, result.signature()), id);
        }
    }

    /**
     * Adds a match to the ranking.
     * @param match The match.
     * @param mask Which of its players had new keys.
     */

    private void addToRanking(Match match, int mask) {
        // One that ended before the last changes what follows it.
        if (!rankings.isNext(match)) {
            rebuild();
            return;
        }

        for (long account : rankings.append(match, mask)) ranks.put(account, gson.toJson(rankings.getRank(account)));
    }

    /**
     * Works the whole ranking out from the results.
     */

    private void rebuild() {
        List<Match> history = new ArrayList<>();

        for (byte[] bytes : results.values()) {
            SignedResult result = SignedResult.read(bytes);

            // Somebody edited the file.
            if (!result.isVerified()) throw new IllegalStateException("Invalid stored result");

            history.add(result.match());
        }

        rankings = Rankings.rebuild(history, match -> youngSlots.get(match.id().toString()));
        ranks.clear();
        rankings.getRanks().forEach((account, rank) -> ranks.put(account, gson.toJson(rank)));
    }

    /**
     * Writes everything to disk.
     */

    private void commit() {
        store.commit();
        store.sync();
    }

    /**
     * @param row A player of a match.
     * @return Whether its account was deleted.
     */

    private boolean isDeleted(RosterEntry row) {
        return deleted.containsKey(row.seat().account());
    }

    /**
     * Finds the copies a receiver has not confirmed. Walking on from the last one keeps a refused
     * copy from holding up those behind it.
     * @param account The player's account, or 0 for the hub.
     * @param after The signature to go on after, empty to start over.
     * @param limit The most copies.
     * @return The results.
     */

    public synchronized List<SignedResult> getWaiting(long account, String after, int limit) {
        String prefix = getKey(account, "");
        String key = waiting.higherKey(prefix + after);
        List<SignedResult> batch = new ArrayList<>();

        while (key != null && key.startsWith(prefix) && batch.size() < limit) {
            batch.add(SignedResult.read(results.get(waiting.get(key))));
            key = waiting.higherKey(key);
        }

        return batch;
    }

    /**
     * Finds a result.
     * @param id The match's id.
     * @return The signed match, or null.
     */

    public synchronized SignedResult getResult(UUID id) {
        byte[] bytes = results.get(id.toString());

        return bytes == null ? null : SignedResult.read(bytes);
    }

    /**
     * @param account The player's account, or 0 for the hub.
     * @param signature A copy's signature.
     * @return The copy's key.
     */

    private static String getKey(long account, String signature) {
        return account + "/" + signature;
    }

    /**
     * @param root A player's key.
     * @return The name it shows now.
     */

    private String getName(String root) {
        Profile profile = profiles.apply(root);

        // A key the directory lacks still has its tag.
        if (profile != null) return profile.getDisplayName();

        return AccountConstants.UNNAMED_PREFIX + root.substring(0, AccountConstants.TAG_LENGTH).toUpperCase(Locale.ROOT);
    }
}
