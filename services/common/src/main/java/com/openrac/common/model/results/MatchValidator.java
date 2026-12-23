package com.openrac.common.model.results;

import com.openrac.common.net.packets.model.rac3.GameMode;
import com.openrac.common.net.packets.values.Participation;
import com.openrac.common.system.constants.ResultConstants;
import com.openrac.common.utils.auth.PlayerKeys;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Rejects ambiguous bindings and impossible play before either ladder sees a match. One instance
 * checks one match, once.
 */

final class MatchValidator {
    private final Match match;
    private final GameMode mode; // Null for a number the game does not have.

    // Filled from the roster, for the checks after it.
    private final Set<Integer> clients = new HashSet<>();
    private final Set<Integer> sides = new HashSet<>(); // Of the players still there at the end.
    private final Map<Integer, RosterEntry> consoles = new HashMap<>(); // The last player on each console.

    /**
     * @param match The match to check.
     */

    MatchValidator(Match match) {
        this.match = match;
        mode = GameMode.get(match.mode());
    }

    /**
     * @param now Unix milliseconds.
     * @return Whether the match can have happened as described.
     */

    boolean isPlausible(long now) {
        return hasPlausibleHeader(now) && hasPlausibleRoster() && hasPlausibleHosts() && hasPlausibleOutcome();
    }

    /**
     * @param now Unix milliseconds.
     * @return Whether every field is in range by itself.
     */

    private boolean hasPlausibleHeader(long now) {
        boolean identified = PlayerKeys.isValid(match.issuer()) && !match.issuer().equals(SignedResult.GUEST)
                && match.id().version() == 4 && match.id().variant() == 2;
        boolean playable = match.map() >= ResultConstants.FIRST_MAP && match.map() <= ResultConstants.LAST_MAP
                && mode != null
                && (!match.individual() || mode == GameMode.DEATHMATCH)
                && match.limit() >= 0 && match.limit() <= ResultConstants.MAX_LIMIT;
        boolean timed = match.start() > 0 && match.end() > match.start() && match.end() <= now + ResultConstants.CLOCK_SKEW_MS
                && match.getDuration() <= ResultConstants.MAX_DURATION_MS;
        boolean attended = match.roster().size() >= ResultConstants.MIN_PLAYERS && match.roster().size() <= ResultConstants.MAX_PLAYERS
                && !match.hosts().isEmpty() && match.hosts().size() <= ResultConstants.MAX_PLAYERS;

        return identified && playable && timed && attended && match.reason() >= ResultConstants.UNFINISHED && match.reason() <= ResultConstants.LAST_REASON
                && isTeamScorePlausible(match.blue()) && isTeamScorePlausible(match.red());
    }

    /**
     * @param score A team's score.
     * @return Whether it fits its field, and flags can have been carried that fast.
     */

    private boolean isTeamScorePlausible(int score) {
        return score >= 0 && score <= ResultConstants.MAX_TEAM_SCORE && (mode != GameMode.CAPTURE_THE_FLAG
                || score <= ResultConstants.FREE_COUNTS + match.getDuration() / ResultConstants.MS_PER_CAPTURE);
    }

    /**
     * @return Whether every player is there once, in order, on at least two consoles.
     */

    private boolean hasPlausibleRoster() {
        Set<Long> accounts = new HashSet<>();
        Set<String> roots = new HashSet<>();
        int last = -1;

        for (RosterEntry player : match.roster()) {
            Seat seat = player.seat();

            // Slots only grow, so none appears twice.
            if (seat.slot() <= last || !isSeatPlausible(seat) || !isPlayPlausible(player)) return false;

            // An account plays from one console and cannot be its guest.
            if (seat.account() != 0 && (seat.account() > Integer.MAX_VALUE || seat.local() != 0 || !accounts.add(seat.account()) || !roots.add(seat.root())))
                return false;

            // A guest shares the first player's stay.
            if (!isConsolePlausible(player, consoles.put(seat.client(), player))) return false;

            clients.add(seat.client());
            last = seat.slot();

            // Only a side with somebody left can win.
            if (player.state() == Participation.PRESENT) sides.add(seat.getSide());
        }

        return clients.size() >= ResultConstants.MIN_PLAYERS;
    }

    /**
     * @param seat One seat.
     * @return Whether its slot, console, team and identity are in range.
     */

    private boolean isSeatPlausible(Seat seat) {
        int teams = mode == GameMode.DEATHMATCH ? ResultConstants.DEATHMATCH_TEAMS : ResultConstants.TEAMS;
        boolean sided = match.individual() ? seat.team() == -1 : seat.team() >= 0 && seat.team() < teams;

        return seat.slot() < ResultConstants.MAX_PLAYERS && seat.client() >= 0 && seat.client() < ResultConstants.MAX_PLAYERS
                && seat.local() >= 0 && seat.local() < ResultConstants.MAX_CONSOLE_PLAYERS && sided
                && seat.account() >= 0 && PlayerKeys.isValid(seat.root()) && (seat.account() == 0) == seat.root().equals(SignedResult.GUEST);
    }

    /**
     * @param player One player.
     * @return Whether its stay fits the match and its score fits its stay.
     */

    private boolean isPlayPlausible(RosterEntry player) {
        return player.played() >= 0 && player.played() <= match.getDuration() && player.score().isPlausible(player.played());
    }

    /**
     * @param player One player.
     * @param before The player before it on the same console, or null.
     * @return Whether it is the console's first, or the second beside the first.
     */

    private static boolean isConsolePlausible(RosterEntry player, RosterEntry before) {
        // The console's own player comes first.
        if (before == null) return player.seat().local() == 0;

        return player.seat().local() == 1 && before.seat().local() == 0 && before.played() == player.played() && before.state() == player.state();
    }

    /**
     * @return Whether the elections follow each other between consoles of the match.
     */

    private boolean hasPlausibleHosts() {
        int epoch = match.hosts().getFirst().epoch();

        for (HostElection host : match.hosts()) {
            // A gap means the server missed a host.
            if (host.epoch() < 0 || host.epoch() != epoch++ || !clients.contains(host.client())) return false;
        }

        return true;
    }

    /**
     * @return Whether the game would have named this winner.
     */

    private boolean hasPlausibleOutcome() {
        // A partial match claims nothing.
        if (!match.isComplete()) return match.winner() == ResultConstants.NOBODY && match.blue() == 0 && match.red() == 0;

        // Its last host saw the final.
        if (consoles.get(match.hosts().getLast().client()).state() != Participation.PRESENT
                || match.winner() != ResultConstants.NOBODY && !sides.contains(match.winner())) return false;

        // func_L39_00670438 uses separate end conditions for the three game modes.
        return switch (match.reason()) {
            case ResultConstants.FRAG_LIMIT -> mode == GameMode.DEATHMATCH && match.limit() > 0 && match.winner() >= 0
                    && getPoints(match.winner()) >= match.limit();
            case ResultConstants.BASE_DESTROYED -> mode == GameMode.SIEGE && match.winner() >= 0;
            case ResultConstants.CAPTURE_LIMIT -> mode == GameMode.CAPTURE_THE_FLAG && match.limit() > 0 && match.winner() >= 0
                    && match.winner() == findCaptureWinner();
            default -> match.winner() == MatchRules.decideWinner(match.mode(), match.reason(), match.blue(), match.red(), match.winner(), match.roster());
        };
    }

    /**
     * @return The team that reached the capture limit, or NOBODY.
     */

    private int findCaptureWinner() {
        // The game checks the blue team first.
        if (match.blue() >= match.limit()) return 0;

        return match.red() >= match.limit() ? 1 : ResultConstants.NOBODY;
    }

    /**
     * @param side A side of a deathmatch.
     * @return The points of its players who stayed.
     */

    private int getPoints(int side) {
        return match.roster().stream().filter(player -> player.state() == Participation.PRESENT && player.seat().getSide() == side)
                .mapToInt(player -> player.score().getPoints()).sum();
    }
}
