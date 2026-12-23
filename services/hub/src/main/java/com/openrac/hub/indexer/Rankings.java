package com.openrac.hub.indexer;

import com.openrac.hub.accounts.identity.Profile;
import com.openrac.hub.stats.StatsStore.LadderPage;
import com.openrac.hub.stats.StatsStore.LadderRow;
import com.openrac.hub.stats.StatsStore.Position;
import com.openrac.net.packets.Opcodes.Participation;
import com.openrac.results.SignedResult.Match;
import com.openrac.results.SignedResult.Row;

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
 * The local store and the hub project the same ordered records. Late deliveries replay in
 * end-time order, so the repeat discount cannot depend on network or database iteration order.
 */
public final class Rankings {
    /** Shared read surface for the Medius bridge on a hub or a standalone server. */
    public interface Source {
        Rank rank(long account);
        LadderPage page(int index, boolean descending, int start, int count);
        Position position(long account, int index, boolean descending);
    }

    private static final Comparator<Match> ORDER = Comparator.comparingLong(Match::end).thenComparing(Match::id);

    /** An ordered pair used to discount repeated opponents. */

    private record Pair(long player, long opponent) {}
    private final Map<Pair, Integer> repeats = new HashMap<>();
    private final Map<Pair, Integer> otherModes = new HashMap<>();
    private int mode = -1;
    private final Map<Long, Rank> ranks = new HashMap<>();
    // Twice the least common multiple of 1 through 23 opponents.
    private static final long WIN = 10_708_457_760L;
    private final Map<Long, Long> fractions = new HashMap<>();
    private Match last;

    /** Freeze opponent age at match end, independent of delivery or rebuild time. */
    public static int youngSlots(Match match, Function<String, Profile> profiles) {
        int bits = 0;
        for (Row row : match.roster()) {
            if (row.seat().account() == 0) continue;
            Profile profile = profiles.apply(row.seat().root());
            if (profile != null && profile.younger(match.end() / 1000, 7 * 86400)) bits |= 1 << row.seat().slot();
        }
        return bits;
    }

    /** Derived ladder totals for one verified account. */

    public record Rank(String root, int points, int games, int wins, int kills, int deaths, int suicides, int partials, long played) {
        /** The original Medius Stats array has 100 columns. Unused values remain zero. */
        public int[] ladder() {
            int[] stats = new int[100];
            for (int index = 0; index <= 8; index++) stats[index] = value(index);
            return stats;
        }

        private int value(int index) {
            return switch (index) {
                case 0 -> points;
                case 1 -> games;
                case 2 -> wins;
                case 3 -> kills;
                case 4 -> deaths;
                case 5 -> suicides;
                case 6 -> kills - suicides;
                case 7 -> partials;
                case 8 -> (int) Math.min(Integer.MAX_VALUE, played / 1000);
                default -> 0;
            };
        }
    }

    /**
     * @param history Validated results.
     * @return Rankings rebuilt in deterministic match order.
     */

    public static Rankings rebuild(Collection<Match> history) {
        return rebuild(history, ignored -> 0);
    }

    /** A missing mask identifies a result accepted under the original rules. */
    public static Rankings rebuild(Collection<Match> history, Function<Match, Integer> masks) {
        return rebuild(history, masks, -1);
    }

    /** Count opponents across all modes even when displaying a single game mode. */
    public static Rankings rebuild(Collection<Match> history, Function<Match, Integer> masks, int mode) {
        Rankings result = new Rankings();
        result.mode = mode;
        history.stream().sorted(ORDER).forEach(match -> result.append(match, masks.apply(match)));
        return result;
    }

    /**
     * @param match Candidate match.
     * @return Whether this result can be appended without replaying history.
     */

    public boolean ordered(Match match) {
        return last == null || ORDER.compare(last, match) < 0;
    }

    /** Only verified opponents present for half the game can award points. */
    private static boolean eligible(Row row, Match match) {
        return row.seat().account() != 0 && row.played() >= 30_000 && row.played() * 2L >= match.end() - match.start()
                && row.state() == Participation.PRESENT;
    }

    /** Returns only the accounts whose rows need writing in the caller's transaction. */
    public Set<Long> append(Match match, Integer young) {
        if (!ordered(match)) throw new IllegalArgumentException("out of order");
        if (last != null && last.end() / 86_400_000 != match.end() / 86_400_000) {
            repeats.clear();
            otherModes.clear();
        }
        boolean include = mode < 0 || mode == match.mode();
        last = match;
        Set<Long> changed = new HashSet<>();
        for (Row row : match.roster()) {
            long account = row.seat().account();
            if (account == 0 || row.played() < 10_000) continue;
            Rank prior = ranks.getOrDefault(account, new Rank(row.seat().root(), 0, 0, 0, 0, 0, 0, 0, 0));
            boolean finished = match.complete() && eligible(row, match);
            int opponents = 0, weight = 0, halves = 0;
            if (finished) {
                for (Row other : match.roster()) {
                    if (!eligible(other, match) || row.seat().side() == other.seat().side()) continue;
                    Pair pair = new Pair(account, other.seat().account());
                    if (!include) {
                        otherModes.merge(pair, 1, Integer::sum);
                        continue;
                    }
                    int count = repeats.merge(pair, 1, Integer::sum);
                    // Historical mode boards counted only matches in that mode.
                    if (young != null && mode >= 0) count += otherModes.getOrDefault(pair, 0);
                    int age = young != null && (young & (1 << other.seat().slot())) != 0 ? 1 : 2;
                    weight += age * (count == 1 ? 100 : count == 2 || young != null ? 25 : 0);
                    if (young == null || count <= 2) halves += age;
                    opponents++;
                }
            }
            if (!include) continue;
            boolean win = finished && opponents > 0 && row.seat().side() == match.winner();
            int gain = opponents == 0 ? 0 : (win ? 100 : match.winner() == -1 ? 40 : 10) * weight / (200 * opponents);
            long credit = fractions.getOrDefault(account, 0L);
            if (win) credit += WIN / (2 * opponents) * halves;
            fractions.put(account, credit % WIN);
            boolean quitHost = row.state() == Participation.LEFT && match.hosts().stream().anyMatch(h -> h.client() == row.seat().client());
            int points = (int) Math.clamp((long) prior.points + gain - (quitHost ? 10 : 0), 0, Integer.MAX_VALUE);
            ranks.put(account, new Rank(row.seat().root(), points, prior.games + (finished && opponents > 0 ? 1 : 0),
                    prior.wins + (int) (credit / WIN), prior.kills + row.score().kills(), prior.deaths + row.score().deaths(),
                    prior.suicides + row.score().suicides(), prior.partials + (finished && opponents > 0 ? 0 : 1), prior.played + row.played()));
            changed.add(account);
        }
        return changed;
    }

    /** @return A snapshot of derived totals by account. */

    public Map<Long, Rank> snapshot() {
        return Map.copyOf(ranks);
    }

    /**
     * @param id Hub account id.
     * @return Verified totals for this account.
     */

    public Rank get(long id) {
        return ranks.get(id);
    }

    /** Only the requested page needs names and full 100-value rows. */
    public LadderPage page(int index, boolean descending, int start, int count, Function<String, String> display) {
        List<Long> ids = new ArrayList<>(ranks.keySet());
        Comparator<Long> order = Comparator.comparingInt(id -> ranks.get(id).value(index));
        ids.sort((descending ? order.reversed() : order).thenComparingLong(Long::longValue));
        List<LadderRow> page = new ArrayList<>();
        int place = 0;
        for (int i = 0; i < ids.size() && page.size() < count; i++) {
            long id = ids.get(i);
            Rank rank = ranks.get(id);
            if (i == 0 || rank.value(index) != ranks.get(ids.get(i - 1)).value(index)) place = i + 1;
            if (i + 1 >= start) page.add(new LadderRow(place, id, display.apply(rank.root), rank.ladder()));
        }
        return new LadderPage(ids.size(), page);
    }

    /**
     * @param account Hub account id.
     * @param index Statistic column.
     * @param descending Whether larger values rank first.
     * @return The position and population of the verified ladder.
     */

    public Position position(long account, int index, boolean descending) {
        Rank rank = ranks.get(account);
        if (rank == null) return new Position(0, ranks.size());
        int place = 1;
        int value = rank.value(index);
        for (Rank other : ranks.values())
            if (descending ? other.value(index) > value : other.value(index) < value) place++;
        return new Position(place, ranks.size());
    }
}
