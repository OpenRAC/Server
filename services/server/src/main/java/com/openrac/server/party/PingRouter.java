package com.openrac.server.party;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.MatchState;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.server.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.utils.logger.Log;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Reliable RAC3 team markers. Only the server can name a session or select an audience.
 */
public final class PingRouter extends IncomingPacket {
    private static final int CANCEL = 4;
    private static final long SECOND = 1_000_000_000L;
    private static final AtomicInteger generations = new AtomicInteger();

    /**
     * Creates the packet, limited by its own ingress bucket.
     */

    public PingRouter() {
        super(true, Connection::getPingLimit);
    }

    /**
     * Hands the marker request to the sender's party.
     * @param connection The connection that sent the request.
     * @param payload The marker envelope.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        Session sender = connection.getSession();
        Party party = sender.getParty();

        // Markers only travel inside a party.
        if (party == null) drop(sender, -1, 0, "party");
        else party.ping(sender, payload, System.nanoTime());
    }

    /**
     * Logs a dropped marker request.
     * @param sender The session that sent it.
     * @param slot The sender's seat slot, or -1 when unknown.
     * @param id The marker id, or 0 when unknown.
     * @param reason Why it was dropped.
     */

    private static void drop(Session sender, int slot, int id, String reason) {
        sender.getStats().reject(sender, "PING", reason);
        Log.debug("Ping drop session=" + sender.getId() + " slot=" + slot + " id=" + id + " reason=" + reason + ".");
    }

    /**
     * @param member The session to check.
     * @param party The party the markers belong to.
     * @return Whether the member is present and negotiated markers, chat and a card.
     */

    private static boolean capable(Session member, Party party) {
        return member.getParty() == party && !member.isAway() && member.canChat() && member.card() != null
                && (member.extensions() & NetworkConstants.EXT_PING) != 0;
    }

    /**
     * Stored only under the owning party's lock. No timers or late callbacks into another map.
     */

    static final class Markers {
        private final Map<Player, List<Marker>> live = new HashMap<>();
        private final Map<Player, Long> last = new HashMap<>();
        private int generation;
        private int map;
        private List<Party.Seat> seats = List.of();

        /**
         * Advertises acceptance independently of UDP. A changed audience retires queued old requests.
         * @param party The party whose roster or match changed.
         * @param level The current map, used while a match runs.
         * @param reset Whether every live marker must be retired.
         */

        void publish(Party party, int level, boolean reset) {
            // Markers only exist while a match runs.
            int next = party.getState() == MatchState.STARTED ? level : 0;
            List<Party.Seat> roster = party.seats();

            // Nothing to retire or announce before the first match.
            if (next == 0 && generation == 0) return;

            // A new map, roster or reset retires every live marker.
            if (reset || next != map || !roster.equals(seats)) {
                live.clear();
                last.keySet().removeIf(key -> party.getMembers().stream().noneMatch(m -> m.getId() == key.session));
                seats = roster;
                map = next;

                // The counter skips zero, which means no match.
                generation = map == 0 ? 0 : generations.updateAndGet(n -> n == -1 ? 1 : n + 1);
                Log.debug("Ping generation party=" + party.getCode() + " gen=" + generation + " map=" + map + ".");
            }
            OutgoingPacket packet = new OutgoingPacket(Packets.PING.ordinal());
            packet.writeInt(generation);
            packet.writeUnsignedByte(map);
            for (Session member : party.getMembers()) if (capable(member, party)) member.send(packet);
        }

        /**
         * Validates one marker request and sends the accepted marker to the sender's team.
         * @param party The sender's party.
         * @param sender The session that sent the request.
         * @param body The marker envelope.
         * @param now The receive time in nanoseconds.
         */

        void route(Party party, Session sender, InputBuffer body, long now) {
            // Reject a wrong size, an unable sender or a stale generation.
            if (body.size() != 12 || !capable(sender, party) || generation == 0 || body.readInt() != generation) {
                drop(sender, -1, 0, "envelope");
                return;
            }
            int id = body.readUnsignedByte();
            int flags = body.readUnsignedByte();
            int local = flags >> 3;
            int team = party.team(sender);
            int slot = -1;

            // The sender's own seat on the team names the slot.
            for (Party.Seat seat : seats)
                if (seat.session() == sender.getId() && seat.local() == local && seat.team() == team) slot = seat.slot();
            Point point = new Point(body.readUnsignedShort(), body.readUnsignedShort(), body.readUnsignedShort());

            // Reject unseated senders, missing ids and out-of-range points.
            if (team < 0 || slot < 0 || local >= sender.getPlayers() || id == 0
                    || point.x > 32768 || point.y > 32768 || point.z > 32768) {
                drop(sender, slot, id, "seat-or-point");
                return;
            }

            Player player = new Player(sender.getId(), local);
            List<Marker> active = live.computeIfAbsent(player, ignored -> new ArrayList<>(3));
            active.removeIf(m -> now - m.created >= 6 * SECOND);
            boolean cancel = (flags & CANCEL) != 0;
            Marker marker = null;
            for (Marker m : active) {
                // A tap near a live marker toggles it off.
                if (cancel ? m.id == id : m.point.near(point)) {
                    marker = m;
                    break;
                }
            }

            if (marker != null) {
                // A matched marker is removed and announced as a cancel.
                active.remove(marker);
                cancel = true;
            } else if (cancel || active.size() >= 3 || active.stream().anyMatch(m -> m.id == id)
                    || last.containsKey(player) && now - last.get(player) < SECOND) {
                // Unknown cancels, a full list, reused ids and rapid taps are refused.
                drop(sender, slot, id, cancel ? "cancel" : "limit-or-id");
                return;
            } else {
                // Anything else is a new marker.
                marker = new Marker(id, flags & 3, point, now);
                active.add(marker);
                last.put(player, now);
            }

            OutgoingPacket packet = new OutgoingPacket(Packets.PING.ordinal());
            sender.metrics.pings.increment();
            packet.writeInt(sender.getId());
            packet.writeInt(generation);
            packet.writeUnsignedByte(marker.id);

            // The cancel flag tells clients to remove the marker.
            packet.writeUnsignedByte(local << 3 | marker.kind | (cancel ? CANCEL : 0));
            packet.writeShort((short) marker.point.x);
            packet.writeShort((short) marker.point.y);
            packet.writeShort((short) marker.point.z);
            int listeners = 0;
            for (Session member : party.getMembers()) {
                // Only teammates able to show markers get the packet.
                if (!capable(member, party) || party.team(member) != team) continue;
                member.send(packet);
                listeners++;
            }

            // The log names cancels apart from new markers.
            Log.debug("Ping " + (cancel ? "cancel" : "add") + " session=" + sender.getId() + " slot=" + slot
                    + " id=" + marker.id + " team=" + team + " gen=" + generation + " listeners=" + listeners + ".");
        }
    }

    /**
     * One world unit in any direction counts as the same spot, including across rounding edges.
     * @param x The x coordinate.
     * @param y The y coordinate.
     * @param z The z coordinate.
     */

    private record Point(int x, int y, int z) {

        /**
         * @param other The point to compare with.
         * @return Whether the two points are the same spot.
         */

        boolean near(Point other) {
            long dx = x - other.x, dy = y - other.y, dz = z - other.z;
            return dx * dx + dy * dy + dz * dz <= 32 * 32;
        }
    }

    /**
     * One live marker.
     * @param id The client's marker id.
     * @param kind The marker kind bits.
     * @param point Where it points.
     * @param created When it was placed, in nanoseconds.
     */

    private record Marker(int id, int kind, Point point, long created) {}

    /**
     * One local player on one session.
     * @param session The session id.
     * @param local The local player index.
     */

    private record Player(int session, int local) {}
}
