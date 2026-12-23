package com.openrac.server.game.party;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.session.Session;
import com.openrac.server.game.session.SessionMetrics.Counter;
import com.openrac.server.system.constants.MarkerConstants;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The map markers a party's teams show each other. Only the server names a session or picks an
 * audience. Everything here is touched under the party's own lock, which orders deliveries with
 * seat changes, so no timer or late callback can reach into another map.
 */

public final class MarkerBoard {
    private static final GenerationCounter generations = new GenerationCounter();

    private final Party party;

    private final Map<Player, List<Marker>> live = new HashMap<>();
    private final Map<Player, Long> placedAt = new HashMap<>(); // Each player's newest marker, for the cooldown.
    private int generation; // Zero while no match runs.
    private int map;
    private List<Party.Seat> seats = List.of();

    /**
     * @param party The party whose members place the markers.
     */

    MarkerBoard(Party party) {
        this.party = party;
    }

    /**
     * Logs and counts a dropped request.
     * @param sender The session that sent it.
     * @param slot The sender's seat slot, or -1 when unknown.
     * @param id The marker id, or 0 when unknown.
     * @param reason Why it was dropped.
     */

    public static void drop(Session sender, int slot, int id, String reason) {
        sender.getRelay().getStats().reject(sender, "PING", reason);
        Log.debug("Ping drop session=" + sender.getId() + " slot=" + slot + " id=" + id + " reason=" + reason + ".");
    }

    /**
     * Tells the members which generation takes markers, whether or not they use UDP. A changed
     * audience retires every request still on its way.
     * @param level The current map, used while a match runs.
     * @param reset Whether every live marker must be retired.
     */

    void publish(int level, boolean reset) {
        // Markers only exist while a match runs.
        int next = party.getState() == MatchState.STARTED ? level : 0;
        List<Party.Seat> roster = party.getSeats();

        // Nothing to retire or announce before the first match.
        if (next == 0 && generation == 0) return;

        // A new map, roster or reset retires every live marker.
        if (reset || next != map || !roster.equals(seats)) retire(next, roster);

        OutgoingPacket packet = new OutgoingPacket(Packets.PING.ordinal());

        packet.writeInt(generation);
        packet.writeUnsignedByte(map);

        for (Session member : party.getMembers()) if (canMark(member)) member.send(packet);
    }

    /**
     * Drops every live marker and opens the next generation.
     * @param level The map now played, or zero for none.
     * @param roster The seats now taken.
     */

    private void retire(int level, List<Party.Seat> roster) {
        live.clear();
        placedAt.keySet().removeIf(player -> party.getMembers().stream().noneMatch(member -> member.getId() == player.session));

        seats = roster;
        map = level;
        generation = map == 0 ? 0 : generations.next();

        Log.debug("Ping generation party=" + party.getCode() + " gen=" + generation + " map=" + map + ".");
    }

    /**
     * Checks a request, then places or removes the marker and tells the sender's team.
     * @param sender The session that sent the request.
     * @param request The request, or null when it was malformed.
     * @param now The receive time in nanoseconds.
     */

    void place(Session sender, MarkerRequest request, long now) {
        // Reject a wrong size, an unable sender or a stale generation.
        if (request == null || !canMark(sender) || generation == 0 || request.generation() != generation) {
            drop(sender, -1, 0, "envelope");
            return;
        }

        int team = party.getTeam(sender);
        int slot = findSlot(sender, request.getLocal(), team);

        // Reject unseated senders, missing ids and out-of-range points.
        if (team < 0 || slot < 0 || request.getLocal() >= sender.getPlayers() || !request.isValid()) {
            drop(sender, slot, request.id(), "seat-or-point");
            return;
        }

        Player player = new Player(sender.getId(), request.getLocal());
        List<Marker> active = live.computeIfAbsent(player, ignored -> new ArrayList<>(MarkerConstants.MAX_MARKERS));

        active.removeIf(marker -> now - marker.created >= MarkerConstants.LIFETIME_NANOS);

        Marker marker = find(active, request);
        boolean cancel = marker != null;

        // Unknown cancels, a full list, reused ids and rapid taps are refused.
        if (!cancel && (request.isCancel() || !canPlace(player, active, request, now))) {
            drop(sender, slot, request.id(), request.isCancel() ? "cancel" : "limit-or-id");
            return;
        }

        // A matched marker is removed; anything else is a new one.
        if (cancel) active.remove(marker);
        else {
            marker = new Marker(request.id(), request.getKind(), request.point(), now);
            active.add(marker);
            placedAt.put(player, now);
        }

        int listeners = announce(sender, player, team, marker, cancel);

        // The log names cancels apart from new markers.
        Log.debug("Ping " + (cancel ? "cancel" : "add") + " session=" + sender.getId() + " slot=" + slot
                + " id=" + marker.id + " team=" + team + " gen=" + generation + " listeners=" + listeners + ".");
    }

    /**
     * Sends a placed or removed marker to the sender's team.
     * @param sender The session that sent the request.
     * @param player The local player behind it.
     * @param team The sender's team.
     * @param marker The marker.
     * @param cancel Whether it was removed.
     * @return How many members were told.
     */

    private int announce(Session sender, Player player, int team, Marker marker, boolean cancel) {
        OutgoingPacket packet = new OutgoingPacket(Packets.PING.ordinal());

        sender.getMetrics().count(Counter.PINGS);

        packet.writeInt(sender.getId());
        packet.writeInt(generation);
        packet.writeUnsignedByte(marker.id);
        // The cancel flag tells clients to remove the marker.
        packet.writeUnsignedByte(player.local << NetworkConstants.MARKER_LOCAL_SHIFT | marker.kind | (cancel ? NetworkConstants.MARKER_CANCEL : 0));
        packet.writeShort((short) marker.point.x());
        packet.writeShort((short) marker.point.y());
        packet.writeShort((short) marker.point.z());

        int listeners = 0;

        for (Session member : party.getMembers()) {
            // Only teammates able to show markers get the packet.
            if (!canMark(member) || party.getTeam(member) != team) continue;

            member.send(packet);
            listeners++;
        }

        return listeners;
    }

    /**
     * Finds the marker a request is about: the one it cancels, or a live one a tap falls on.
     * @param active The player's live markers.
     * @param request The request.
     * @return The marker, or null when the request is about none of them.
     */

    private static Marker find(List<Marker> active, MarkerRequest request) {
        for (Marker marker : active) {
            // A tap near a live marker toggles it off.
            if (request.isCancel() ? marker.id == request.id() : marker.point.isNear(request.point())) return marker;
        }

        return null;
    }

    /**
     * @param sender The session asking.
     * @param local The local player behind the request.
     * @param team The sender's team.
     * @return The slot of that player's seat on the team, or -1 for none.
     */

    private int findSlot(Session sender, int local, int team) {
        int slot = -1;

        for (Party.Seat seat : seats)
            // The sender's own seat on the team names the slot.
            if (seat.session() == sender.getId() && seat.local() == local && seat.team() == team) slot = seat.slot();

        return slot;
    }

    /**
     * @param player The local player asking.
     * @param active Its live markers.
     * @param request The request.
     * @param now The receive time in nanoseconds.
     * @return Whether it may place another: with room, a fresh id and the cooldown over.
     */

    private boolean canPlace(Player player, List<Marker> active, MarkerRequest request, long now) {
        Long placed = placedAt.get(player);

        return active.size() < MarkerConstants.MAX_MARKERS && active.stream().noneMatch(marker -> marker.id == request.id())
                && (placed == null || now - placed >= MarkerConstants.COOLDOWN_NANOS);
    }

    /**
     * @param member The session to check.
     * @return Whether the member is present and negotiated markers, chat and a card.
     */

    private boolean canMark(Session member) {
        return member.getParty() == party && !member.isAway() && member.canChat() && member.getCard() != null
                && member.getClient().hasExtension(CapabilityConstants.EXT_PING);
    }

    /**
     * One live marker.
     * @param id The client's marker id.
     * @param kind The marker kind bits.
     * @param point Where it points.
     * @param created When it was placed, in nanoseconds.
     */

    private record Marker(int id, int kind, MarkerRequest.Point point, long created) {
    }

    /**
     * One local player on one session.
     * @param session The session id.
     * @param local The local player index.
     */

    private record Player(int session, int local) {
    }
}
