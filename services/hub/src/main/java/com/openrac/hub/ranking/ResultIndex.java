package com.openrac.hub.ranking;

import com.openrac.common.database.results.RankingRow;
import com.openrac.common.database.results.RankingUpdate;
import com.openrac.common.database.results.ResultDao;
import com.openrac.common.database.results.ResultIndexDao;
import com.openrac.common.database.results.ResultReceiptRow;
import com.openrac.common.database.results.SignedResultRow;
import com.openrac.common.database.stats.LadderPage;
import com.openrac.common.database.stats.LadderPosition;
import com.openrac.common.model.results.Match;
import com.openrac.common.model.results.RosterEntry;
import com.openrac.common.model.results.Seat;
import com.openrac.common.model.results.SignedResult;
import com.openrac.common.net.packets.values.Receipt;
import com.openrac.common.ranking.Rank;
import com.openrac.common.ranking.RankingSource;
import com.openrac.common.ranking.Rankings;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.system.constants.RankingConstants;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * The signed results this hub accepted and the ladder they add up to. It is the single writer of
 * both: registered servers and players go through the same validation, match ids and deletions.
 */

public final class ResultIndex implements RankingSource {
    private final ResultIndexDao results;
    private final TrustPolicy trust;
    private final Function<String, Profile> profiles;

    private final Map<UUID, SignedResult> records = new HashMap<>();
    private final Map<UUID, Integer> youngSlots; // Fixed at admission. Older results have none.
    private final Set<UUID> deletedMatches;
    private final Set<Long> deletedAccounts;
    private Rankings rankings = new Rankings();

    /**
     * Rebuilds the index from accepted results and deletions.
     * @param results Where the hub stores them.
     * @param trust The accepted issuers.
     * @param profiles Looks up a player key in the current verified directory.
     */

    public ResultIndex(ResultIndexDao results, TrustPolicy trust, Function<String, Profile> profiles) {
        this.results = results;
        this.trust = trust;
        this.profiles = profiles;

        youngSlots = new HashMap<>(results.findWeights());
        deletedMatches = results.findDeletedMatches();
        deletedAccounts = results.findDeletedAccounts();

        for (SignedResultRow row : results.findAll()) load(SignedResult.read(row.envelope()));

        /* Recover if a process stopped after committing a directory deletion but
         * before its notification. */
        purge();
    }

    /**
     * @param result A stored result.
     */

    private void load(SignedResult result) {
        records.put(result.match().id(), result);

        for (RosterEntry player : result.match().roster()) {
            Profile profile = player.seat().account() == 0 ? null : profiles.apply(player.seat().root());

            // The directory may have deleted the player since.
            if (profile != null && profile.deleted()) deletedAccounts.add(profile.id());
        }
    }

    /**
     * @param account A hub account id.
     * @return Its verified totals, or null without any.
     */

    @Override
    public synchronized Rank getRank(long account) {
        return rankings.getRank(account);
    }

    /**
     * @param column The column to sort by.
     * @param descending Whether larger values rank first.
     * @param start The first position, from 1.
     * @param count The most rows.
     * @return One page of the verified ladder.
     */

    @Override
    public synchronized LadderPage getPage(int column, boolean descending, int start, int count) {
        return rankings.getPage(column, descending, start, count, root -> profiles.apply(root).getDisplayName());
    }

    /**
     * @param account A hub account id.
     * @param column The column to sort by.
     * @param descending Whether larger values rank first.
     * @return Its position, and how many accounts the verified ladder holds.
     */

    @Override
    public synchronized LadderPosition getPosition(long account, int column, boolean descending) {
        return rankings.getPosition(account, column, descending);
    }

    /**
     * Takes a result a server or a player delivers.
     * @param envelope The signed bytes.
     * @param uploader The delivering account, 0 for a registered server.
     * @param now The hub's time in Unix milliseconds.
     * @return What the sender is told.
     */

    public synchronized Receipt accept(byte[] envelope, long uploader, long now) {
        SignedResult result;

        try {
            result = SignedResult.read(envelope);
        } catch (IllegalArgumentException malformed) {
            return Receipt.REJECTED;
        }

        // A player may only deliver a match it took part in.
        if (uploader != 0 && !hasPlayer(result.match(), uploader)) return Receipt.REJECTED;

        Receipt status = check(result, now);

        // Refusals leave no trace.
        if (status != Receipt.STORED) return status;

        SignedResult known = records.get(result.match().id());

        // The first envelope of a match stays.
        if (known == null) store(result, envelope, uploader, now);
        else {
            // Competing signatures never overwrite the original index entry.
            status = known.equals(result) ? Receipt.DUPLICATE : Receipt.CONFLICT;
            results.addReceipt(result.match().id(), createReceipt(result, uploader, status, now));
        }

        return status;
    }

    /**
     * @param result A well-formed result.
     * @param now Unix milliseconds.
     * @return STORED if it may enter the index, or why not.
     */

    private Receipt check(SignedResult result, long now) {
        Match match = result.match();

        // Only the operator's issuers count.
        if (!trust.isTrusted(match)) return Receipt.UNTRUSTED;
        if (!match.isPlausible(now) || !result.isVerified()) return Receipt.REJECTED;
        // A deleted match never returns.
        if (deletedMatches.contains(match.id())) return Receipt.DELETED;

        for (RosterEntry player : match.roster()) {
            Receipt status = check(player.seat());

            // One unknown player spoils the match.
            if (status != Receipt.STORED) return status;
        }

        return Receipt.STORED;
    }

    /**
     * @param seat One player's identity.
     * @return STORED if the directory confirms it, or why not.
     */

    private Receipt check(Seat seat) {
        // Guests have no identity to confirm.
        if (seat.account() == 0) return Receipt.STORED;
        if (deletedAccounts.contains(seat.account())) return Receipt.DELETED;

        Profile profile = profiles.apply(seat.root());

        // The server must have seen the key's own account.
        if (profile == null || profile.id() != seat.account() || !profile.root().equals(seat.root())) return Receipt.REJECTED;

        return profile.deleted() ? Receipt.DELETED : Receipt.STORED;
    }

    /**
     * Adds a new result to the ladder and stores both together.
     * @param result The result.
     * @param envelope Its signed bytes.
     * @param uploader The delivering account, or 0.
     * @param now Unix milliseconds.
     */

    private void store(SignedResult result, byte[] envelope, long uploader, long now) {
        Match match = result.match();
        int young = getYoungSlots(match, profiles);

        youngSlots.put(match.id(), young);
        records.put(match.id(), result);

        try {
            results.insert(new SignedResultRow(match.id(), match.issuer(), match.end(), envelope), young, append(match, young),
                    createReceipt(result, uploader, Receipt.STORED, now));
        } catch (RuntimeException exception) {
            youngSlots.remove(match.id());
            records.remove(match.id());
            replay();
            throw exception;
        }
    }

    /**
     * @param match A new match.
     * @param young Its new accounts.
     * @return What it changes on the ladder.
     */

    private RankingUpdate append(Match match, int young) {
        // A late delivery changes the discount of every match after it.
        if (!rankings.isNext(match)) {
            replay();
            return createUpdate();
        }

        return new RankingUpdate(false, rankings.append(match, young).stream().map(this::createRow).toList());
    }

    /**
     * Removes an account's shared results and never takes one again.
     * @param account The deleted account.
     */

    public synchronized void deleteAccount(long account) {
        // An unnamed identity never had a result.
        if (account <= 0) return;

        deletedAccounts.add(account);
        purge();
    }

    /**
     * Takes every match away that a deleted account played in.
     */

    private void purge() {
        for (SignedResult result : List.copyOf(records.values())) {
            Match match = result.match();

            // Redaction would invalidate the shared envelope, so the whole match goes.
            if (match.roster().stream().noneMatch(player -> deletedAccounts.contains(player.seat().account()))) continue;

            records.remove(match.id());
            youngSlots.remove(match.id());
            deletedMatches.add(match.id());
        }

        replay();
        results.delete(deletedAccounts, deletedMatches, createUpdate());
    }

    /**
     * Rechecks key history, every signature and every identity after a trust policy change.
     */

    public synchronized void rebuild() {
        replay();
        results.saveRankings(createUpdate());
    }

    /**
     * Projects the ladder again from every result that still counts.
     */

    private void replay() {
        long now = System.currentTimeMillis();
        List<Match> matches = records.values().stream().filter(result -> check(result, now) == Receipt.STORED).map(SignedResult::match).toList();

        rankings = Rankings.rebuild(matches, match -> youngSlots.get(match.id()));
    }

    /**
     * @param result A delivered result.
     * @param uploader The delivering account, or 0.
     * @param status What becomes of it.
     * @param now Unix milliseconds.
     * @return The delivery. It tells the route without identifying the forwarding player.
     */

    private static ResultReceiptRow createReceipt(SignedResult result, long uploader, Receipt status, long now) {
        return new ResultReceiptRow(uploader == 0 ? "SERVER" : "PLAYER", status, result.match().issuer(), result.signature(), now, now, 1);
    }

    /**
     * @return The whole ladder as it is now.
     */

    private RankingUpdate createUpdate() {
        return new RankingUpdate(true, rankings.getRanks().keySet().stream().map(this::createRow).toList());
    }

    /**
     * @param account An account on the ladder.
     * @return Its line.
     */

    private RankingRow createRow(long account) {
        Rank rank = rankings.getRank(account);

        return new RankingRow(account, rank.points(), rank.games(), rank.wins(), rank.kills(), rank.deaths(), rank.suicides(), rank.partials(), rank.played());
    }

    /**
     * Freezes opponent age at match end, independent of delivery or rebuild time.
     * @param match A match.
     * @param profiles Looks up a player key.
     * @return Its new accounts, one bit per slot.
     */

    public static int getYoungSlots(Match match, Function<String, Profile> profiles) {
        int slots = 0;

        for (RosterEntry player : match.roster()) {
            Profile profile = player.seat().account() == 0 ? null : profiles.apply(player.seat().root());

            // An unknown player is refused elsewhere.
            if (profile != null && profile.isYounger(match.end() / 1000, RankingConstants.YOUNG_ACCOUNT_SECONDS)) slots |= 1 << player.seat().slot();
        }

        return slots;
    }

    /**
     * @return Where the results are stored, for an API in the same process.
     */

    public ResultDao getResults() {
        return results;
    }

    /**
     * @param match A match.
     * @param account An account.
     * @return Whether it took part.
     */

    private static boolean hasPlayer(Match match, long account) {
        return match.roster().stream().anyMatch(player -> player.seat().account() == account);
    }
}
