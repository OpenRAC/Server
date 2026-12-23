package com.openrac.common.ranking;

import com.openrac.common.database.stats.LadderPage;
import com.openrac.common.database.stats.LadderPosition;
import com.openrac.common.database.stats.LadderRow;
import com.openrac.common.model.results.Match;
import com.openrac.common.model.results.RosterEntry;
import com.openrac.common.net.packets.values.Participation;
import com.openrac.common.system.constants.LadderConstants;
import com.openrac.common.system.constants.ResultConstants;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * The ladder a history of signed matches adds up to. A server's local store and the hub project the
 * same ordered records. Late deliveries replay in end-time order, so the repeat discount cannot
 * depend on network or database iteration order.
 */

public final class Rankings {
    private static final Comparator<Match> order = Comparator.comparingLong(Match::end).thenComparing(Match::id);

    private final int mode;
    private final Map<Long, Rank> ranks = new HashMap<>();
    private final Map<Long, Long> credits = new HashMap<>(); // Parts of a win, in WIN_UNITS.
    private Match last;

    // Meetings of the day so far.
    private final Map<Pair, Integer> meetings = new HashMap<>(); // In this ladder's mode.
    private final Map<Pair, Integer> otherMeetings = new HashMap<>();

    /**
     * Creates an empty ladder across all modes.
     */

    public Rankings() {
        this(LadderConstants.EVERY_MODE);
    }

    /**
     * @param mode The game mode it shows, or EVERY_MODE.
     */

    private Rankings(int mode) {
        this.mode = mode;
    }

    /**
     * @param history Validated results between established accounts.
     * @return Rankings rebuilt in deterministic match order.
     */

    public static Rankings rebuild(Collection<Match> history) {
        return rebuild(history, ignored -> 0);
    }

    /**
     * @param history Validated results.
     * @param youngSlots Each match's new accounts. Null marks a result accepted under the original rules.
     * @return Rankings across all modes.
     */

    public static Rankings rebuild(Collection<Match> history, Function<Match, Integer> youngSlots) {
        return rebuild(history, youngSlots, LadderConstants.EVERY_MODE);
    }

    /**
     * Counts opponents across all modes even when displaying a single one.
     * @param history Validated results.
     * @param youngSlots Each match's new accounts. Null marks a result accepted under the original rules.
     * @param mode The game mode to show, or EVERY_MODE.
     * @return Its rankings.
     */

    public static Rankings rebuild(Collection<Match> history, Function<Match, Integer> youngSlots, int mode) {
        Rankings rankings = new Rankings(mode);

        history.stream().sorted(order).forEach(match -> rankings.append(match, youngSlots.apply(match)));

        return rankings;
    }

    /**
     * Adds the latest match.
     * @param match A validated result, after every other one.
     * @param youngSlots Its new accounts, one bit per slot, or null under the original rules.
     * @return Only the accounts whose totals changed.
     */

    public Set<Long> append(Match match, Integer youngSlots) {
        // An earlier match changes the discount of all later ones.
        if (!isNext(match)) throw new IllegalArgumentException("out of order");

        // A new day forgives every repeat.
        if (last != null && last.end() / LadderConstants.REPEAT_WINDOW_MS != match.end() / LadderConstants.REPEAT_WINDOW_MS) {
            meetings.clear();
            otherMeetings.clear();
        }

        Set<Long> changed = new HashSet<>();

        last = match;

        for (RosterEntry player : match.roster()) {
            long account = player.seat().account();

            // Guests have no totals, and a short visit leaves none.
            if (account == 0 || player.played() < LadderConstants.MIN_PLAYED_MS) continue;

            Opposition opposition = meetOpponents(match, player, youngSlots);

            // Other modes only feed the discount.
            if (!isShown(match)) continue;

            ranks.put(account, advance(ranks.getOrDefault(account, Rank.create(player.seat().root())), match, player, opposition));
            changed.add(account);
        }

        return changed;
    }

    /**
     * Counts a player's opponents in a finished match and notes that they met.
     * @param match The match.
     * @param player One of its players.
     * @param youngSlots Its new accounts, or null under the original rules.
     * @return What the opponents are worth together.
     */

    private Opposition meetOpponents(Match match, RosterEntry player, Integer youngSlots) {
        int count = 0;
        int weight = 0;
        int halves = 0;

        // Nobody earns points from a match without an end.
        if (!match.isComplete() || !isEligible(player, match)) return new Opposition(0, 0, 0);

        for (RosterEntry other : match.roster()) {
            // Teammates and early leavers are no opponents.
            if (!isEligible(other, match) || player.seat().getSide() == other.seat().getSide()) continue;

            Pair pair = new Pair(player.seat().account(), other.seat().account());

            // A single mode's ladder still discounts meetings elsewhere.
            if (!isShown(match)) {
                otherMeetings.merge(pair, 1, Integer::sum);
                continue;
            }

            int met = meetings.merge(pair, 1, Integer::sum);

            // Historical mode boards counted only matches in that mode.
            if (youngSlots != null && mode >= 0) met += otherMeetings.getOrDefault(pair, 0);

            int age = isYoung(other, youngSlots) ? LadderConstants.YOUNG_HALVES : LadderConstants.FULL_HALVES;

            weight += age * getWeight(met, youngSlots != null);
            count++;

            // Under the original rules every meeting could win.
            if (youngSlots == null || met <= LadderConstants.MAX_CREDITED_MEETINGS) halves += age;
        }

        return new Opposition(count, weight, halves);
    }

    /**
     * @param prior The player's totals before the match.
     * @param match The match.
     * @param player The player's part in it.
     * @param opposition What its opponents are worth.
     * @return The totals after it.
     */

    private Rank advance(Rank prior, Match match, RosterEntry player, Opposition opposition) {
        long account = player.seat().account();
        boolean counted = opposition.count > 0;
        boolean won = counted && player.seat().getSide() == match.winner();
        long credit = credits.getOrDefault(account, 0L);
        int gain = 0;

        // Without an opponent that counts, nobody gains.
        if (counted) gain = getPoints(match, won) * opposition.weight / (LadderConstants.FULL_WEIGHT * LadderConstants.FULL_HALVES * opposition.count);

        // Partly discounted opponents add up to whole wins.
        if (won) credit += LadderConstants.WIN_UNITS / (LadderConstants.FULL_HALVES * opposition.count) * opposition.halves;

        credits.put(account, credit % LadderConstants.WIN_UNITS);

        int penalty = isQuitHost(match, player) ? LadderConstants.QUIT_PENALTY : 0;
        int points = (int) Math.clamp((long) prior.points() + gain - penalty, 0, Integer.MAX_VALUE);

        return new Rank(player.seat().root(), points, prior.games() + (counted ? 1 : 0), prior.wins() + (int) (credit / LadderConstants.WIN_UNITS),
                prior.kills() + player.score().kills(), prior.deaths() + player.score().deaths(), prior.suicides() + player.score().suicides(),
                prior.partials() + (counted ? 0 : 1), prior.played() + player.played());
    }

    /**
     * Only the requested page needs names and full rows.
     * @param column The column to sort by.
     * @param descending Whether larger values rank first.
     * @param start The first position, from 1.
     * @param count The most rows.
     * @param names Each player key's display name.
     * @return One page of the ladder.
     */

    public LadderPage getPage(int column, boolean descending, int start, int count, Function<String, String> names) {
        List<Long> accounts = new ArrayList<>(ranks.keySet());
        List<LadderRow> page = new ArrayList<>();
        Comparator<Long> value = Comparator.comparingInt(account -> ranks.get(account).getValue(column));
        int position = 0;

        accounts.sort((descending ? value.reversed() : value).thenComparingLong(Long::longValue));

        for (int i = 0; i < accounts.size() && page.size() < count; i++) {
            Rank rank = ranks.get(accounts.get(i));

            // Equal values share a position.
            if (i == 0 || rank.getValue(column) != ranks.get(accounts.get(i - 1)).getValue(column)) position = i + 1;

            // Earlier rows only count towards the position.
            if (i + 1 >= start) page.add(new LadderRow(position, accounts.get(i), names.apply(rank.root()), rank.getLadder()));
        }

        return new LadderPage(accounts.size(), page);
    }

    /**
     * @param account A hub account id.
     * @param column The column to sort by.
     * @param descending Whether larger values rank first.
     * @return Its position, 0 without a match, and how many accounts the ladder holds.
     */

    public LadderPosition getPosition(long account, int column, boolean descending) {
        Rank rank = ranks.get(account);

        // An account without a match has no position.
        if (rank == null) return new LadderPosition(0, ranks.size());

        int value = rank.getValue(column);
        long ahead = ranks.values().stream().filter(other -> descending ? other.getValue(column) > value : other.getValue(column) < value).count();

        return new LadderPosition((int) ahead + 1, ranks.size());
    }

    /**
     * @param account A hub account id.
     * @return Its totals, or null without a match.
     */

    public Rank getRank(long account) {
        return ranks.get(account);
    }

    /**
     * @return A copy of all totals by account.
     */

    public Map<Long, Rank> getRanks() {
        return Map.copyOf(ranks);
    }

    /**
     * @param match A finished match.
     * @param won Whether the player's side won it.
     * @return Points against fresh, established opponents.
     */

    private static int getPoints(Match match, boolean won) {
        // The winner takes the most.
        if (won) return LadderConstants.WIN_POINTS;

        return match.winner() == ResultConstants.NOBODY ? LadderConstants.DRAW_POINTS : LadderConstants.LOSS_POINTS;
    }

    /**
     * @param met Which meeting of the day it is.
     * @param weighted Whether the match counts under the current rules.
     * @return What the opponent is worth, in percent.
     */

    private static int getWeight(int met, boolean weighted) {
        // The day's first meeting counts in full.
        if (met == 1) return LadderConstants.FULL_WEIGHT;

        // The original rules ignored every meeting after the second.
        return met == LadderConstants.MAX_CREDITED_MEETINGS || weighted ? LadderConstants.REPEAT_WEIGHT : 0;
    }

    /**
     * @param match A candidate match.
     * @return Whether it can be appended without replaying history.
     */

    public boolean isNext(Match match) {
        return last == null || order.compare(last, match) < 0;
    }

    /**
     * @param match A match.
     * @return Whether this ladder shows its mode.
     */

    private boolean isShown(Match match) {
        return mode < 0 || mode == match.mode();
    }

    /**
     * @param player One of a match's players.
     * @param youngSlots The match's new accounts, or null under the original rules.
     * @return Whether its account was new.
     */

    private static boolean isYoung(RosterEntry player, Integer youngSlots) {
        return youngSlots != null && (youngSlots & (1 << player.seat().slot())) != 0;
    }

    /**
     * Only verified players present for half the game can award points.
     * @param player One of a match's players.
     * @param match The match.
     * @return Whether it counts as an opponent.
     */

    private static boolean isEligible(RosterEntry player, Match match) {
        return player.seat().account() != 0 && player.played() >= LadderConstants.MIN_ELIGIBLE_MS && player.played() * 2L >= match.end() - match.start()
                && player.state() == Participation.PRESENT;
    }

    /**
     * @param match A match.
     * @param player One of its players.
     * @return Whether it left after its console had hosted.
     */

    private static boolean isQuitHost(Match match, RosterEntry player) {
        return player.state() == Participation.LEFT && match.hosts().stream().anyMatch(host -> host.client() == player.seat().client());
    }

    /**
     * An ordered pair of players, to discount repeated opponents.
     * @param player An account.
     * @param opponent Another account.
     */

    private record Pair(long player, long opponent) {}

    /**
     * What a player's opponents in one match are worth.
     * @param count How many count.
     * @param weight Their weights together, in percent and doubled.
     * @param halves Their halves of a win together.
     */

    private record Opposition(int count, int weight, int halves) {}
}
