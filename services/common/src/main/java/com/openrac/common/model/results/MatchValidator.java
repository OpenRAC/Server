package com.openrac.common.model.results;

import com.openrac.common.model.games.OnlineGame;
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

    // Filled from the roster, for the checks after it.
    private final Set<Integer> clients = new HashSet<>();
    private final Set<Integer> sides = new HashSet<>(); // Of the players still there at the end.
    private final Map<Integer, RosterEntry> consoles = new HashMap<>(); // The last player on each console.

    /**
     * @param match The match to check.
     */

    MatchValidator(Match match) {
        this.match = match;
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
        boolean playable = match.game().isMap(match.map()) && match.game().isMode(match.mode())
                && (!match.individual() || !isTeamMode()) && (match.individual() || match.game() != OnlineGame.DEADLOCKED || !DeadlockedRules.isAlwaysAlone(match.mode()))
                && match.limit() >= 0 && match.limit() <= ResultConstants.MAX_LIMIT;
        boolean timed = match.start() > 0 && match.end() > match.start() && match.end() <= now + ResultConstants.CLOCK_SKEW_MS
                && match.getDuration() <= ResultConstants.MAX_DURATION_MS;
        boolean attended = match.roster().size() >= ResultConstants.MIN_PLAYERS && match.roster().size() <= ResultConstants.MAX_PLAYERS
                && !match.hosts().isEmpty() && match.hosts().size() <= ResultConstants.MAX_PLAYERS;

        return identified && playable && timed && attended && match.reason() >= ResultConstants.UNFINISHED && match.reason() <= match.game().getLastReason()
                && match.teams().size() == match.game().getTeamScores() && match.teams().stream().allMatch(this::isTeamScorePlausible);
    }

    /**
     * @param score A team's score.
     * @return Whether it fits its field, and flags can have been carried that fast.
     */

    private boolean isTeamScorePlausible(int score) {
        return score >= 0 && score <= ResultConstants.MAX_TEAM_SCORE && (match.mode() != GameMode.CAPTURE_THE_FLAG.ordinal()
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
        int teams = getTeams();
        boolean sided = match.individual() ? seat.team() == -1 : seat.team() >= 0 && seat.team() < teams;

        return seat.slot() < ResultConstants.MAX_PLAYERS && seat.client() >= 0 && seat.client() < ResultConstants.MAX_PLAYERS
                && seat.local() >= 0 && seat.local() < ResultConstants.MAX_CONSOLE_PLAYERS && sided
                && seat.account() >= 0 && PlayerKeys.isValid(seat.root()) && (seat.account() == 0) == seat.root().equals(SignedResult.GUEST);
    }

    /**
     * @return Whether the mode is played only in teams: the first two of either game, siege or
     * Conquest and capture the flag.
     */

    private boolean isTeamMode() {
        return match.mode() <= GameMode.CAPTURE_THE_FLAG.ordinal();
    }

    /**
     * @return How many teams the mode can have.
     */

    private int getTeams() {
        // Deadlocked has as many as players in its own rooms.
        if (match.game() == OnlineGame.DEADLOCKED) return ResultConstants.DEADLOCKED_TEAMS;

        // Alone, each of eight players is a side.
        return isTeamMode() ? ResultConstants.TEAMS : ResultConstants.DEATHMATCH_TEAMS;
    }

    /**
     * @param player One player.
     * @return Whether its stay fits the match and its score fits its stay.
     */

    private boolean isPlayPlausible(RosterEntry player) {
        return player.played() >= 0 && player.played() <= match.getDuration() && player.score().isPlausible(player.played(), match.game())
                && (match.game() != OnlineGame.DEADLOCKED || DeadlockedRules.isTimePlausible(match, player.score()));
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
        if (!match.isComplete()) return match.winner() == ResultConstants.NOBODY && match.teams().stream().allMatch(score -> score == 0);

        // Its last host saw the final.
        if (consoles.get(match.hosts().getLast().client()).state() != Participation.PRESENT
                || match.winner() != ResultConstants.NOBODY && !sides.contains(match.winner())) return false;

        // Each game has its own ways to end a match.
        return match.game() == OnlineGame.DEADLOCKED ? DeadlockedRules.isOutcomePlausible(match) : MatchRules.isOutcomePlausible(match);
    }
}
