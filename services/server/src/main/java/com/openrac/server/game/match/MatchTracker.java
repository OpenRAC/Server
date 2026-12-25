package com.openrac.server.game.match;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.model.results.HostElection;
import com.openrac.common.model.results.Match;
import com.openrac.common.model.results.RosterEntry;
import com.openrac.common.model.results.Seat;
import com.openrac.common.model.results.SignedResult;
import com.openrac.common.net.packets.values.Participation;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.ResultConstants;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.packets.game.out.ResultStartPacket;
import com.openrac.server.system.constants.MatchConstants;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Follows one started match to its result. The host reports the scores, and the end only counts
 * when it equals what the game itself told every player. Callers hold the party's lock.
 */

public final class MatchTracker {
    private final UUID id = UUID.randomUUID();
    private final String issuer;
    private final OnlineGame game;
    private final MatchSettings settings;
    private final int width; // How many score columns a report has.
    private final long wallStart; // The same moment in UTC, and elapsed.
    private final long start;
    private final Consumer<Match> save;

    private final Map<Integer, Attendance> players = new HashMap<>(); // By slot in the party.
    private final List<Seat> roster; // Everybody who started, local players included.
    private final List<HostElection> hosts = new ArrayList<>();
    private final Scoreboard scores; // As of the last checkpoint.

    private Session host;
    private int sequence; // The last report taken from this host.
    private boolean reported; // Whether any host ever sent a checkpoint.
    private boolean conflicting; // Two different ends were seen, so none counts.
    private boolean finished;
    private Observation broadcast; // The end the game told every player, or null.

    /**
     * Freezes the starting players and settings.
     * @param party The party.
     * @param epoch How many times its host has changed.
     * @param settings The accepted settings.
     * @param issuer The key the result will be signed with.
     * @param now Elapsed milliseconds from Clock.now().
     * @param save Takes the finished result.
     */

    public MatchTracker(Party party, int epoch, MatchSettings settings, String issuer, long now, Consumer<Match> save) {
        this.settings = settings;
        this.issuer = issuer;
        this.save = save;

        start = now;
        wallStart = System.currentTimeMillis();
        game = OnlineGame.get(party.getFamily());
        width = Math.max(game.getSlots(), party.getSize());

        for (Session session : party.getMembers()) {
            int client = party.getSlot(session);

            players.put(client, new Attendance(session, client));
        }

        roster = party.getSeats().stream().map(this::createSeat).toList();
        scores = new Scoreboard(game, roster, players);
        elect(party.getHost(), epoch, now);
    }

    /**
     * Freezes a player's seat. A session is a console, so only its first local player can own the
     * account.
     * @param seat The seat the settings gave it.
     * @return The seat in the result.
     */

    private Seat createSeat(Party.Seat seat) {
        Attendance player = players.values().stream()
                .filter(other -> other.getSession().getId() == seat.session())
                .findFirst()
                .orElseThrow();
        Session member = player.getSession();
        boolean ranked = seat.local() == 0 && member.getAccountId() > 0 && !member.getPlayerKey().isEmpty();

        Log.debug("Result member match=" + id + " session=" + member.getId() + " client=" + player.getClient() + " slot=" + seat.slot() + ".");

        return new Seat(seat.slot(), player.getClient(), seat.local(), seat.team(), ranked ? member.getAccountId() : 0,
                ranked ? member.getPlayerKey() : SignedResult.GUEST);
    }

    /**
     * Lets a new host report from now on. Without one who played from the start, the match ends
     * with what was reported.
     * @param next The new host.
     * @param epoch How many times the party's host has changed.
     * @param now Elapsed milliseconds from Clock.now().
     */

    public void elect(Session next, int epoch, long now) {
        // The result is already signed.
        if (finished) return;

        Attendance player = findPlayer(next);

        // A newcomer has no seat to report from.
        if (player == null || hosts.size() == MatchConstants.MAX_HOSTS || roster.stream().noneMatch(seat -> seat.client() == player.getClient())) {
            finishEarly(now);
            return;
        }

        host = next;
        hosts.add(new HostElection(epoch, player.getClient()));
        broadcast = null;
        sequence = 0;

        for (Attendance other : players.values()) announce(other);

        Log.info("Result host match=" + id + " session=" + next.getId() + " client=" + player.getClient() + " epoch=" + epoch + ".");
    }

    /**
     * Starts a player's play time, once it has loaded the match.
     * @param session The player.
     * @param now Elapsed milliseconds from Clock.now().
     */

    public void startPlaying(Session session, long now) {
        Attendance player = findPlayer(session);

        // Only players on the starting roster count time.
        if (!finished && player != null) player.start(now);
    }

    /**
     * Counts a player in again after its connection came back.
     * @param session The player.
     * @param now Elapsed milliseconds from Clock.now().
     */

    public void resume(Session session, long now) {
        Attendance player = findPlayer(session);

        // Whoever left for good stays out of the result.
        if (finished || player == null || player.getState() != Participation.AWAY) return;

        player.resume(now);
        announce(player);
    }

    /**
     * Stops a player's play time.
     * @param session The player.
     * @param reason How it left.
     * @param now Elapsed milliseconds from Clock.now().
     */

    public void leave(Session session, Participation reason, long now) {
        Attendance player = findPlayer(session);

        // Not on the starting roster, or the result is already signed.
        if (player == null || finished) return;

        player.stop(reason, now);
        Log.debug("Result departure match=" + id + " session=" + session.getId() + " client=" + player.getClient()
                + " reason=" + reason + " played=" + player.getPlayed(now) + ".");
    }

    /**
     * Notes that the host removed a player, or gave the match up. Right before the end that costs
     * the host its own result.
     * @param actor The player who did it.
     * @param now Elapsed milliseconds from Clock.now().
     */

    public void noteHostAction(Session actor, long now) {
        // Only the host's removals can bend the result.
        if (actor == host && !finished) findPlayer(actor).noteHostAction(now);
    }

    /**
     * Takes the end of the match as the game told it to every player.
     * @param end The end. A second, different one cannot replace the first.
     */

    public void corroborate(Observation end) {
        // The result is already signed.
        if (finished) return;

        // Two different endings cannot both be true.
        if (broadcast != null && !broadcast.equals(end)) conflicting = true;

        broadcast = end;
    }

    /**
     * Takes a report from the host. One from the previous match or host, or a repeated one, is
     * dropped.
     * @param sender The player who sent it.
     * @param terminal Whether it claims to be the end.
     * @param data The match's id, the host's epoch, the report's number and the scores.
     * @param now Elapsed milliseconds from Clock.now().
     * @return Whether it was accepted.
     */

    public boolean observe(Session sender, boolean terminal, ByteBuffer data, long now) {
        // Only the present host reports, and only during the match.
        if (finished || sender != host || sender.isAway() || !findPlayer(sender).isPresent()) return false;
        // A report has one size for this party.
        if (data.remaining() != MatchConstants.REPORT_HEADER_BYTES + Observation.getSize(width, game)) return false;
        // It must name this match and the current host.
        if (!id.equals(new UUID(data.getLong(), data.getLong())) || hosts.getLast().epoch() != data.getInt()) return false;

        int number = data.getInt();

        // Reports may overtake each other, or arrive twice.
        if (number <= sequence || data.get(data.position()) != width) return false;

        Observation report = Observation.read(data, width, game);

        // Only the end the game told every player counts.
        if (terminal && (!report.isEnd(game) || !report.isConfirmedBy(broadcast))) {
            conflicting = true;
            return false;
        }

        // No score may jump, and nothing follows two endings.
        if (!terminal && (!report.isCheckpoint() || broadcast != null) || !scores.isPlausible(report, now) || conflicting) return false;

        sequence = number;

        // The final report ends the match.
        if (terminal) return finish(report, now);

        scores.take(report);
        reported = true;
        Log.debug("Result checkpoint match=" + id + " epoch=" + hosts.getLast().epoch() + " seq=" + number + ".");

        return true;
    }

    /**
     * Ends the match without an agreed end, on the last checkpoint. A host that gave it up before
     * one is still recorded, with nothing but attendance.
     * @param now Elapsed milliseconds from Clock.now().
     */

    public void finishEarly(long now) {
        // The result is already signed.
        if (finished) return;

        // Nothing was ever reported, and nobody is to blame.
        if (!reported && !isLateAction(now)) {
            finished = true;
            Log.debug("Result drop match=" + id + " reason=no-evidence.");
            return;
        }

        publish(createMatch(null, now));
    }

    /**
     * Ends the match on the host's last report.
     * @param end The report.
     * @param now Elapsed milliseconds from Clock.now().
     * @return Whether the result makes sense.
     */

    private boolean finish(Observation end, long now) {
        Match result = createMatch(end, now);

        // Nobody would accept a result that cannot have happened.
        if (!result.isPlausible(wallStart + now - start)) return false;

        // The host emptied the match just before its end.
        if (isLateAction(now)) {
            scores.take(end);
            result = createMatch(null, now);
        }

        publish(result);
        return true;
    }

    /**
     * Hands the result over, once.
     * @param match The result.
     */

    private void publish(Match match) {
        finished = true;
        Log.info("Result finish match=" + id + " complete=" + match.isComplete() + " conflict=" + conflicting + " winner=" + match.winner() + ".");
        save.accept(match);
    }

    /**
     * Puts the result together.
     * @param end The agreed end, or null when the match stopped without one.
     * @param now Elapsed milliseconds from Clock.now().
     * @return The match, not signed yet.
     */

    private Match createMatch(Observation end, long now) {
        List<RosterEntry> rows = scores.createRows(end, now);
        long wallEnd = wallStart + now - start;

        // Without an end there is neither a reason nor a winner.
        if (end == null) return new Match(game, id, issuer, settings.map(), settings.mode(), settings.rules(), settings.individual(), settings.limit(),
                wallStart, wallEnd, hosts, ResultConstants.UNFINISHED, Collections.nCopies(game.getTeamScores(), 0), ResultConstants.NOBODY, rows);

        return new Match(game, id, issuer, settings.map(), settings.mode(), settings.rules(), settings.individual(), settings.limit(),
                wallStart, wallEnd, hosts, end.reason(), end.teams(), end.decideWinner(game, settings, rows), rows);
    }

    /**
     * Tells a player's game which match to report on.
     * @param player The player.
     */

    private void announce(Attendance player) {
        Session session = player.getSession();

        // Older clients know nothing of results.
        if (finished || !player.isPresent() || !session.getClient().hasExtension(CapabilityConstants.EXT_RESULTS)) return;

        session.send(new ResultStartPacket(id, hosts.getLast().epoch(), host.getId(), width, sequence));
    }

    /**
     * Finds a player who started the match.
     * @param session Its session.
     * @return The player, or null for a newcomer.
     */

    private Attendance findPlayer(Session session) {
        for (Attendance player : players.values())
            // A session keeps one seat for the whole match.
            if (player.getSession() == session) return player;

        return null;
    }

    /**
     * @param now Elapsed milliseconds from Clock.now().
     * @return Whether a host removed a player in the last minute.
     */

    private boolean isLateAction(long now) {
        return players.values().stream().anyMatch(player -> player.hasActedLately(now));
    }

    /**
     * Tells whether everybody still sits where it started. A settings change must not move an
     * account to another team or slot.
     * @param current The party's seats now.
     * @return Whether nobody present moved.
     */

    public boolean isSeated(List<Party.Seat> current) {
        for (Seat seat : roster) {
            Attendance player = players.get(seat.client());
            Party.Seat expected = new Party.Seat(player.getSession().getId(), seat.local(), seat.slot(), seat.team());

            // A present player moved to another seat or team.
            if (player.isPresent() && !current.contains(expected)) return false;
        }

        return true;
    }

    /**
     * @return The match's id, which outlives every host.
     */

    public UUID getId() {
        return id;
    }
}
