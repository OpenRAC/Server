package com.openrac.server.results;

import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Opcodes.Participation;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.results.SignedResult;
import com.openrac.results.SignedResult.Host;
import com.openrac.results.SignedResult.Match;
import com.openrac.results.SignedResult.Row;
import com.openrac.results.SignedResult.Score;
import com.openrac.results.SignedResult.Seat;
import com.openrac.server.Session;
import com.openrac.server.party.Party;
import com.openrac.utils.logger.Log;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Per STARTED transition, serialized by the party lock. Only the accepted game settings assign
 * seats. A HELLO slot is a console, so only its first local player can own an account.
 */
public final class MatchTracker {
    private final UUID id = UUID.randomUUID();
    private final List<Seat> roster;
    private final Map<Integer, Attendance> players = new HashMap<>();
    private final List<Host> hosts = new ArrayList<>();
    private final String issuer;
    private final int map, mode, rules, limit, width;
    private final boolean individual;
    private final long wall, start;
    private final Consumer<Match> save;
    private Session host;
    private int sequence;
    private boolean finished, conflict;
    private Observation broadcast;
    private long checkpoint = -1;
    private final Score[] scores = new Score[24];

    /** Accumulated play time for one console and its local players. */

    private static final class Attendance {
        final Session session;
        final int client;
        long since = -1;
        int played;
        long hostAction = Long.MIN_VALUE;
        Participation state = Participation.PRESENT;

        Attendance(Session session, int client) {
            this.session = session;
            this.client = client;
        }

        int time(long now) {
            return played + (since < 0 ? 0 : (int) Math.max(0, now - since));
        }
    }

    /**
     * Freezes the starting roster and settings.
     * @param party Starting room.
     * @param epoch Current host generation.
     * @param map Validated level.
     * @param mode Game mode.
     * @param rules Settings rule word.
     * @param limit Score or capture target.
     * @param individual Whether each player scores separately.
     * @param issuer Signing identity.
     * @param now Monotonic start time.
     * @param save Destination for a corroborated result.
     */

    public MatchTracker(Party party, int epoch, int map, int mode, int rules, int limit, boolean individual,
                        String issuer, long now, Consumer<Match> save) {
        this.map = map;
        this.mode = mode;
        this.rules = rules;
        this.limit = limit;
        this.individual = individual;
        this.issuer = issuer;
        this.start = now;
        this.wall = System.currentTimeMillis();
        this.save = save;
        width = Math.max(8, party.getSize());
        for (Session session : party.getMembers()) {
            int client = party.getSlot(session);
            players.put(client, new Attendance(session, client));
        }
        List<Seat> seats = new ArrayList<>();
        for (Party.Seat seat : party.seats()) {
            Attendance player = players.values().stream().filter(p -> p.session.getId() == seat.session()).findFirst().orElseThrow();
            Session member = player.session;
            boolean ranked = seat.local() == 0 && member.getAccountId() > 0 && !member.getPlayerKey().isEmpty();
            seats.add(new Seat(seat.slot(), player.client, seat.local(), seat.team(), ranked ? member.getAccountId() : 0,
                    ranked ? member.getPlayerKey() : SignedResult.GUEST));
            scores[seat.slot()] = Score.ZERO;
            Log.debug("Result member match=" + id + " session=" + member.getId() + " client=" + player.client + " slot=" + seat.slot() + ".");
        }
        roster = List.copyOf(seats);
        elect(party.getHost(), epoch, now);
    }

    /** @return The match identifier retained across host elections. */

    public UUID id() {
        return id;
    }

    private Attendance member(Session session) {
        for (Attendance player : players.values()) if (player.session == session) return player;
        return null;
    }

    /**
     * Transfers reporting authority to an elected host.
     * @param next New host.
     * @param epoch New host generation.
     * @param now Monotonic election time.
     */

    public void elect(Session next, int epoch, long now) {
        if (finished) return;
        Attendance player = member(next);
        if (player == null || hosts.size() == 24 || roster.stream().noneMatch(s -> s.client() == player.client)) {
            partial(now);
            return;
        }
        host = next;
        hosts.add(new Host(epoch, player.client));
        broadcast = null;
        sequence = 0;
        for (Attendance p : players.values()) announce(p);
        Log.info("Result host match=" + id + " session=" + next.getId() + " client=" + player.client + " epoch=" + epoch + ".");
    }

    private void announce(Attendance player) {
        if (finished || player.state != Participation.PRESENT || (player.session.extensions() & Opcodes.EXT_RESULTS) == 0) return;
        OutgoingPacket packet = new OutgoingPacket(Packets.RESULTS.ordinal(), Opcodes.Results.START.ordinal());
        packet.writeLong(id.getMostSignificantBits());
        packet.writeLong(id.getLeastSignificantBits());
        packet.writeInt(hosts.getLast().epoch());
        packet.writeInt(host.getId());
        packet.writeUnsignedByte(width);
        packet.writeInt(sequence);
        player.session.send(packet);
    }

    /** The load and away intervals never become play time. */
    public void ready(Session session, long now) {
        Attendance p = member(session);
        if (!finished && p != null && p.state == Participation.PRESENT && p.since < 0) p.since = now;
    }

    /**
     * Restores attendance for a resumed connection.
     * @param session Returning participant.
     * @param now Monotonic return time.
     */

    public void resume(Session session, long now) {
        Attendance p = member(session);
        if (!finished && p != null && p.state == Participation.AWAY) {
            p.state = Participation.PRESENT;
            ready(session, now);
            announce(p);
        }
    }

    /**
     * Ends an attendance interval.
     * @param session Departing participant.
     * @param reason Participation outcome.
     * @param now Monotonic departure time.
     */

    public void leave(Session session, Participation reason, long now) {
        Attendance player = member(session);
        if (player == null || finished) return;
        player.played = player.time(now);
        player.since = -1;
        player.state = reason;
        Log.debug("Result departure match=" + id + " session=" + session.getId() + " client=" + player.client
                + " reason=" + reason + " played=" + player.played + ".");
    }

    /**
     * Attributes discretionary removal or abandonment to the current host.
     * @param actor Responsible player.
     * @param now Monotonic milliseconds.
     */

    public void hostAction(Session actor, long now) {
        if (actor == host && !finished) member(actor).hostAction = now;
    }

    private boolean lateAction(long now) {
        return players.values().stream().anyMatch(p -> p.hostAction >= now - 60_000);
    }

    /** A mid-match settings change cannot move a present account to another team or slot. */
    public boolean seated(List<Party.Seat> current) {
        for (Seat seat : roster) {
            Attendance player = players.get(seat.client());
            if (player.state != Participation.PRESENT) continue;
            if (!current.contains(new Party.Seat(player.session.getId(), seat.local(), seat.slot(), seat.team()))) return false;
        }
        return true;
    }

    /** A second, different retail final cannot replace the first. */
    public void corroborate(Observation retail) {
        if (finished) return;
        if (broadcast != null && !broadcast.equals(retail)) conflict = true;
        broadcast = retail;
    }

    /** Reject observations from the previous match, previous host or a retransmitted checkpoint. */
    public boolean observe(Session sender, boolean terminal, ByteBuffer data, long now) {
        if (finished || sender != host || sender.isAway() || member(sender).state != Participation.PRESENT
                || data.remaining() != 34 + width * 9 || !id.equals(new UUID(data.getLong(), data.getLong()))
                || hosts.getLast().epoch() != data.getInt()) return false;
        int next = data.getInt();
        if (next <= sequence || data.get(data.position()) != width) return false;
        Observation report = Observation.read(data, width);
        if (terminal) {
            if (report.reason() < 1 || report.reason() > 5 || !report.equals(broadcast)) {
                conflict = true;
                return false;
            }
        } else if (report.reason() != 0 || report.objective() != -1 || report.blue() != 0 || report.red() != 0 || broadcast != null) return false;

        for (Seat seat : roster) {
            Attendance p = players.get(seat.client());
            if (p.state != Participation.PRESENT) continue;
            Score score = report.scores().get(seat.slot());
            if (!score.plausible(p.time(now)) || !score.follows(scores[seat.slot()])) return false;
        }
        if (conflict) return false;
        sequence = next;
        if (terminal) {
            Match result = snapshot(report, now);
            if (!result.plausible(wall + now - start)) return false;
            if (lateAction(now)) {
                for (Seat seat : roster)
                    if (players.get(seat.client()).state == Participation.PRESENT) scores[seat.slot()] = report.scores().get(seat.slot());
                result = snapshot(null, now);
            }
            finish(result);
        } else {
            for (Seat seat : roster)
                if (players.get(seat.client()).state == Participation.PRESENT) scores[seat.slot()] = report.scores().get(seat.slot());
            checkpoint = now;
            Log.debug("Result checkpoint match=" + id + " epoch=" + hosts.getLast().epoch() + " seq=" + next + ".");
        }
        return true;
    }

    private Match snapshot(Observation end, long now) {
        List<Row> rows = new ArrayList<>();
        for (Seat seat : roster) {
            Attendance p = players.get(seat.client());
            Score score = end != null && p.state == Participation.PRESENT ? end.scores().get(seat.slot()) : scores[seat.slot()];
            Participation state = end == null && p.hostAction >= now - 60_000 ? Participation.LEFT : p.state;
            rows.add(new Row(seat, p.time(now), state, score));
        }
        int winner = end == null ? -1 : SignedResult.decide(mode, end.reason(), end.blue(), end.red(), end.objective(), rows);
        return new Match(id, issuer, map, mode, rules, individual, limit, wall, wall + now - start, hosts,
                end == null ? 0 : end.reason(), end == null ? 0 : end.blue(), end == null ? 0 : end.red(), winner, rows);
    }

    /** Without a checkpoint, a host forfeiture records only attendance and zero observed scores. */
    public void partial(long now) {
        if (finished) return;
        if (checkpoint < 0 && !lateAction(now)) {
            finished = true;
            Log.debug("Result drop match=" + id + " reason=no-evidence.");
            return;
        }
        finish(snapshot(null, now));
    }

    private void finish(Match match) {
        finished = true;
        Log.info("Result finish match=" + id + " complete=" + match.complete() + " conflict=" + conflict + " winner=" + match.winner() + ".");
        save.accept(match);
    }
}
