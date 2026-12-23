package com.openrac.server.fairplay;

import com.openrac.fairplay.Evidence;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.MatchState;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.server.Session;
import com.openrac.server.hub.Telemetry;
import com.openrac.server.party.Party;
import com.openrac.utils.logger.Log;

import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** One party's review-only observation state. All methods run under its lock. */
public final class Flags {
    private boolean detectIdle;
    /** A reporter can vote once per target. */
    private record Vote(int target, String reporter) {}
    /** The time and reasons of a recent vote. */
    private record Claim(long time, int mask) {}
    private final Map<Vote, Claim> claims = new HashMap<>();
    private final Map<Integer, Long> corroborated = new HashMap<>();
    private TrafficGaps traffic = new TrafficGaps();
    private int generation;

    /**
     * Configures optional idle observations.
     * @param detectIdle Whether to evaluate neutral input summaries.
     */

    public Flags(boolean detectIdle) {
        this.detectIdle = detectIdle;
    }

    /**
     * Asks capable players for activity summaries in this game.
     */

    public void enableIdle() {
        detectIdle = true;
    }

    /**
     * @param host Current host.
     * @param now Monotonic nanoseconds.
     * @return Whether repeated gaps call for a new host.
     */

    public boolean unstable(Session host, long now) {
        return traffic.unstable(host.getId(), now);
    }

    private static boolean capable(Session session) {
        return (session.extensions() & NetworkConstants.EXT_FAIRPLAY) != 0;
    }

    /** The acknowledgement also retires old submissions, including on host migration. */
    public void reset(int next, List<Session> present) {
        generation = next;
        traffic = new TrafficGaps();
        claims.clear();
        corroborated.clear();
        for (Session member : present) {
            if (!capable(member)) continue;
            OutgoingPacket packet = new OutgoingPacket(Packets.INTEGRITY.ordinal(), Opcodes.Integrity.OBSERVE.ordinal());
            packet.writeInt(next);
            /* A default server has no use for input summaries. Do not request them. */
            if (detectIdle && next != 0) packet.writeUnsignedByte(1);
            member.send(packet);
        }
    }

    /** Measured independently for legacy TCP, typed TCP and admitted state over either transport. */
    public void movement(Party party, Session session, int map, int mode, long now) {
        if (generation == 0 || map < 40 || map > 55 || session.isAway()) return;
        long gap = traffic.movement(session.getId(), now);
        if (gap > 0) emit(party, session, Evidence.GAP, "TRAFFIC_GAP", new Evidence(generation, -1, map, mode, 0, 0, 0, gap, ""));
    }

    /**
     * @param member Console selected by the host.
     * @param seats Current validated roster.
     * @param now Monotonic observation time in nanoseconds.
     * @return Whether every local player has recent sustained neutral input.
     */

    public boolean idle(Session member, List<Party.Seat> seats, long now) {
        int count = 0;
        for (Party.Seat seat : seats) {
            // A kick removes both players on a split console.
            if (seat.session() != member.getId()) continue;

            // One active or unreported seat rules out an idle label.
            if (!traffic.idle(member.getId(), seat.slot(), now)) return false;

            count++;
        }
        return count > 0 && count == member.getPlayers();
    }

    private static boolean seated(List<Party.Seat> seats, Session member, int slot) {
        return seats.stream().anyMatch(s -> s.session() == member.getId() && (slot == -1 || s.slot() == slot));
    }

    /** Accept identities only from the live connection and the validated settings roster. */
    public void receive(Party party, Session sender, int map, int mode, int op, InputBuffer body, long now) {
        if (!capable(sender) || sender.isAway() || sender.getParty() != party || generation == 0 || party.getState() != MatchState.STARTED
                || body.size() < 4 || body.readInt() != generation || map < 40 || map > 55 || mode < 0 || mode > 2) {
            drop(sender, -1, "generation");
            return;
        }
        List<Party.Seat> seats = party.seats();
        if (op == Opcodes.Integrity.ACTIVITY.ordinal() && body.size() == 2) {
            int slot = body.readUnsignedByte();
            int active = body.readUnsignedByte();
            if (active > 1 || !seated(seats, sender, slot))
                drop(sender, slot, "activity");
            else if (detectIdle) {
                long duration = traffic.activity(sender.getId(), slot, active == 1, now);
                if (duration > 0) emit(party, sender, Evidence.IDLE, "AFK", new Evidence(generation, slot, map, mode, 0, 0, 0, duration, ""));
            }
            return;
        }
        if (op != Opcodes.Integrity.CLAIM.ordinal() || body.size() < 9) {
            drop(sender, -1, "shape");
            return;
        }
        int target = body.readInt();
        int slot = body.readUnsignedByte();
        int overlay = body.readUnsignedByte();
        int game = body.readUnsignedByte();
        int mask = body.readUnsignedByte();
        int rows = body.readUnsignedByte();
        Session subject = party.getMembers().stream().filter(s -> s.getId() == target).findFirst().orElse(null);
        if (subject == null || subject == sender || subject.isAway() || subject.getParty() != party
                || !sender.adminProtocol() && party.isHost(subject) == party.isHost(sender) || !seated(seats, subject, slot) || !seated(seats, sender, -1)
                || sender.getAccountId() > 0 && sender.getAccountId() == subject.getAccountId()
                || overlay < 40 || overlay > 55 || overlay % 10 != map % 10 || game != mode) {
            drop(sender, slot, "audience");
            return;
        }
        if (rows > Evidence.MAX_ROWS || rows * Evidence.ROW != body.size()) {
            drop(sender, slot, "size");
            return;
        }
        byte[] samples = body.readRemainingBytes();
        if (!Evidence.valid(mask, samples)) {
            drop(sender, slot, "evidence");
            return;
        }
        // Count one independent observation per identity. Different reasons cannot confirm each other.
        String who = !sender.getPlayerKey().isEmpty() ? "key:" + sender.getPlayerKey()
                : !sender.getInstallId().isEmpty() ? "device:" + sender.getInstallId() : "session:" + sender.getId();
        claims.values().removeIf(c -> now - c.time >= 60_000_000_000L);
        Vote vote = new Vote(target, who);
        if (claims.putIfAbsent(vote, new Claim(now, mask)) != null) return;
        long reporters = claims.keySet().stream().filter(v -> v.target == target).count();
        if (reporters > 1) {
            boolean agrees = claims.entrySet().stream().anyMatch(e -> e.getKey().target == target && !e.getKey().equals(vote)
                    && (e.getValue().mask & mask) != 0);
            // Corroboration requires server-observed movement.
            if (!agrees || !subject.reports.witnessed(generation, com.openrac.utils.Clock.now())
                    || now - corroborated.getOrDefault(target, now - 60_000_000_000L) < 60_000_000_000L) return;
            corroborated.put(target, now);
        }
        long reporter = sender.getPlayerKey().isEmpty() ? 0 : sender.getAccountId();
        emit(party, subject, Evidence.CLAIM, Evidence.checks(mask).getFirst(), new Evidence(generation, slot, overlay, mode,
                reporter, sender.getId(), mask, 0, Base64.getEncoder().encodeToString(samples)));
    }

    private static void drop(Session sender, int slot, String reason) {
        Log.debug("Fair drop session=" + sender.getId() + " slot=" + slot + " reason=" + reason + ".");
    }

    private static void emit(Party party, Session target, String source, String reason, Evidence evidence) {
        com.openrac.server.moderation.ModerationStore.local.flag(target.getPlayerKey());
        Telemetry.flag(target, party, source, reason, evidence);
        Log.info("Fair flag party=" + party.getCode() + " session=" + target.getId() + " client=" + party.getSlot(target)
                + " slot=" + evidence.slot() + " source=" + source + " reason=" + reason + " reporter=" + evidence.reporterSession() + ".");
    }
}
