package com.openrac.server.controllers;

import com.openrac.common.model.fairplay.Evidence;
import com.openrac.common.net.packets.model.events.CompletedMatch;
import com.openrac.common.net.packets.model.events.EventKind;
import com.openrac.common.net.packets.model.events.ServerEvent;
import com.openrac.common.net.packets.model.servers.ServerMember;
import com.openrac.common.net.packets.model.servers.ServerReport;
import com.openrac.common.net.packets.model.servers.ServerRoom;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.HubConstants;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Collects what happens on the server between two reports to the hub, and puts the reports
 * together. An unavailable hub must not build an unlimited backlog.
 */

public final class TelemetryController {
    private static final long started = System.nanoTime();

    private static final List<ServerEvent> events = new ArrayList<>();
    private static final List<ServerEvent> flags = new ArrayList<>(); // Apart, so they never push out an event.
    private static final Map<Refusal, Long> refusals = new HashMap<>(); // How often each happened.

    private TelemetryController() {}

    /**
     * Notes something that happened to a player or a room.
     * @param type What happened.
     * @param session The player, or null for a refused client.
     * @param room Its party, or null.
     * @param reason The outcome.
     * @param round The integrity round, 0 for anything else.
     */

    public static synchronized void logEvent(EventKind type, Session session, Party room, String reason, int round) {
        // Integrity rounds have no separate sample attachment.
        UUID result = type == EventKind.INTEGRITY && room != null ? room.getMatch().getResultId() : null;

        append(new ServerEvent(type, getCode(room), session == null ? 0 : session.getAccountId(), session == null ? 0 : session.getId(),
                reason, "", 1, round, System.currentTimeMillis(), null, null, result));
    }

    /**
     * Notes a finished match.
     * @param room Its party.
     * @param match The final settings, duration and players.
     */

    public static synchronized void logMatch(Party room, CompletedMatch match) {
        append(new ServerEvent(EventKind.ROOM, room.getCode(), room.getHost().getAccountId(), room.getHost().getId(), "COMPLETED", "", 1, 0,
                System.currentTimeMillis(), match));
    }

    /**
     * Notes that a player's message was dropped. Repeats are counted, never kept with their
     * contents.
     * @param session The player.
     * @param reason Why it was dropped.
     * @param channel The game channel it was on.
     */

    public static synchronized void logRefusal(Session session, String reason, String channel) {
        Refusal key = new Refusal(session.getId(), session.getAccountId(), getCode(session.getParty()), reason, channel);

        // Known ones only count up, whatever the backlog.
        if (refusals.size() < HubConstants.MAX_REFUSALS || refusals.containsKey(key)) refusals.merge(key, 1L, Long::sum);
    }

    /**
     * Notes a sign of cheating, with its evidence.
     * @param target The player.
     * @param room Its party.
     * @param source Who saw it.
     * @param reason What it was.
     * @param evidence The samples and durations behind it.
     */

    public static synchronized void logFlag(Session target, Party room, String source, String reason, Evidence evidence) {
        // The newest are worth more to a reviewer.
        if (flags.size() >= HubConstants.MAX_FLAGS) {
            ServerEvent discarded = flags.removeFirst();

            Log.debug("Fair drop session=" + discarded.session() + " slot=" + discarded.evidence().slot() + " reason=backlog.");
        }

        flags.add(new ServerEvent(EventKind.SUSPICIOUS, room.getCode(), target.getAccountId(), target.getId(), reason, source,
                1, 0, System.currentTimeMillis(), null, evidence, room.getMatch().getResultId()));
    }

    /**
     * Puts the report to the hub together: everybody online, every room, and what happened since
     * the last one.
     * @return The report.
     */

    public static ServerReport createReport() {
        synchronized (PartyController.class) {
            List<ServerRoom> rooms = PartyController.getParties().stream().map(Party::snapshot).toList();
            List<ServerMember> members = SessionController.getSessions().stream().map(Session::snapshot).toList();
            double load = Math.max(0, ManagementFactory.getOperatingSystemMXBean().getSystemLoadAverage());
            long uptime = (System.nanoTime() - started) / 1_000_000_000L;

            return new ServerReport(uptime, load, RegionController.isDraining(), members, rooms, drainEvents(), drainFlags());
        }
    }

    /**
     * Takes the events and refusals so far. Parties are asked for their state before this, since
     * they log events while they hold their own lock.
     * @return The events, then one entry per refusal.
     */

    private static synchronized List<ServerEvent> drainEvents() {
        List<ServerEvent> batch = new ArrayList<>(events);
        long now = System.currentTimeMillis();

        refusals.forEach((refusal, count) -> batch.add(new ServerEvent(EventKind.REFUSAL, refusal.room(), refusal.account(), refusal.session(),
                refusal.reason(), refusal.channel(), count, 0, now)));
        events.clear();
        refusals.clear();

        return batch;
    }

    /**
     * Takes the signs of cheating so far.
     * @return The flags.
     */

    private static synchronized List<ServerEvent> drainFlags() {
        List<ServerEvent> batch = List.copyOf(flags);

        flags.clear();

        return batch;
    }

    /**
     * Keeps an event for the next report.
     * @param event The event.
     */

    private static void append(ServerEvent event) {
        // Without a hub, the oldest make room.
        if (events.size() >= HubConstants.MAX_EVENTS) events.removeFirst();

        events.add(event);
    }

    /**
     * @param room A party, or null.
     * @return Its code, empty for none.
     */

    private static String getCode(Party room) {
        return room == null ? "" : room.getCode();
    }

    /**
     * What refusals are counted by. The account stays known after a disconnect.
     * @param session The player's session.
     * @param account Its account.
     * @param room Its party's code.
     * @param reason Why the message was dropped.
     * @param channel The game channel it was on.
     */

    private record Refusal(int session, long account, String room, String reason, String channel) {}
}
