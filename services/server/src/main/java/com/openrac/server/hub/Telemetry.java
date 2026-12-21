package com.openrac.server.hub;

import com.openrac.fairplay.Evidence;
import com.openrac.net.packets.model.Admin;
import com.openrac.server.Session;
import com.openrac.server.SessionRegistry;
import com.openrac.server.party.Party;
import com.openrac.server.party.PartyController;
import com.openrac.utils.logger.Log;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;

/** Lifetime counters are independent of the relay logger's reset interval. */

public final class Telemetry {
    private static final long started = System.nanoTime();
    private static final List<Admin.Event> flags = new ArrayList<>();
    private static final List<Admin.Event> events = new ArrayList<>();
    private static final Map<Refusal, Long> refusals = new HashMap<>();

    public final long since = System.currentTimeMillis();
    public final LongAdder udp = new LongAdder();
    public final LongAdder fallback = new LongAdder();
    public final LongAdder voice = new LongAdder();
    public final LongAdder chat = new LongAdder();
    public final LongAdder pings = new LongAdder();
    public volatile long roomSince;
    public volatile String version = "";
    public volatile String mods = "UNKNOWN";
    public volatile String integrity = "UNKNOWN";
    public volatile String disconnect = "CONNECTION_CLOSED";
    private int lastEcho = -1;
    public volatile int rtt = -1;
    public volatile int jitter = -1;

    /**
     * @param sample Elapsed milliseconds between challenge and authenticated echo.
     */

    public void echo(int sample) {
        // Jitter needs at least two observations.
        if (lastEcho >= 0) jitter = Math.abs(sample - lastEcho);
        lastEcho = sample;
        // Delayed echoes include client scheduling. Prefer the initial TLS measurement.
        if (rtt < 0) rtt = sample;
    }

    /**
     * @param session Sender identified by the relay.
     * @param reason Drop classification.
     * @param channel Decoded game channel.
     */

    public static synchronized void refuse(Session session, String reason, String channel) {
        Party party = session.getParty();
        Refusal key = new Refusal(session.getId(), session.getAccountId(), party == null ? "" : party.getCode(), reason, channel);
        // Coalesce high-rate refusals without retaining packet contents.
        if (refusals.size() < 256 || refusals.containsKey(key)) refusals.merge(key, 1L, Long::sum);
    }

    /**
     * @param type Event category.
     * @param session Affected player, absent for refused admissions.
     * @param room Related party, if any.
     * @param reason Outcome.
     * @param round Integrity round or zero.
     */

    public static synchronized void event(Admin.Kind type, Session session, Party room, String reason, int round) {
        // Integrity rounds have no separate sample attachment.
        java.util.UUID result = type == Admin.Kind.INTEGRITY && room != null ? room.resultId() : null;
        append(new Admin.Event(type, room == null ? "" : room.getCode(), session == null ? 0 : session.getAccountId(),
                session == null ? 0 : session.getId(), reason, "", 1, round, System.currentTimeMillis(), null, null, result));
    }

    /**
     * @param room Ending party.
     * @param match Final settings, duration and participants.
     */

    public static synchronized void complete(Party room, Admin.Completed match) {
        append(new Admin.Event(Admin.Kind.ROOM, room.getCode(), room.getHost().getAccountId(), room.getHost().getId(), "COMPLETED", "", 1, 0,
                System.currentTimeMillis(), match));
    }

    /** Bound attachments separately so an unavailable hub cannot displace lifecycle events. */
    public static synchronized void flag(Session target, Party room, String source, String reason, Evidence evidence) {
        if (flags.size() >= 64) {
            Admin.Event discarded = flags.removeFirst();
            Log.debug("Fair drop session=" + discarded.session() + " slot=" + discarded.evidence().slot() + " reason=backlog.");
        }
        flags.add(new Admin.Event(Admin.Kind.SUSPICIOUS, room.getCode(), target.getAccountId(), target.getId(), reason, source,
                1, 0, System.currentTimeMillis(), null, evidence, room.resultId()));
    }

    private static synchronized List<Admin.Event> drainFlags() {
        List<Admin.Event> batch = List.copyOf(flags);
        flags.clear();
        return batch;
    }

    /** A missing hub must not build an unlimited backlog. */

    private static void append(Admin.Event event) {
        if (events.size() >= 256) events.removeFirst();
        events.add(event);
    }

    /** @return A coherent membership snapshot and the interval's bounded events. */

    public static Admin.Report report() {
        synchronized (PartyController.class) {
            List<Party> parties = PartyController.parties();
            List<Admin.Room> rooms = parties.stream().map(Party::snapshot).toList();
            List<Admin.Member> members = SessionRegistry.members().stream().map(Session::snapshot).toList();
            double load = Math.max(0, ManagementFactory.getOperatingSystemMXBean().getSystemLoadAverage());
            return new Admin.Report((System.nanoTime() - started) / 1_000_000_000L, load, RegionAdmin.draining, members, rooms, drain(), drainFlags());
        }
    }

    /** Copy under the event lock after releasing individual party locks. */

    private static synchronized List<Admin.Event> drain() {
        List<Admin.Event> batch = new ArrayList<>(events);
        refusals.forEach((key, count) -> batch.add(new Admin.Event(Admin.Kind.REFUSAL, key.room, key.account, key.session, key.reason, key.channel, count,
                0, System.currentTimeMillis())));
        events.clear();
        refusals.clear();
        return batch;
    }

    /** Aggregation dimensions retain account attribution through a disconnect. */

    private record Refusal(int session, long account, String room, String reason, String channel) {}
}
