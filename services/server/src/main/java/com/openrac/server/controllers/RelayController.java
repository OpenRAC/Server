package com.openrac.server.controllers;

import io.netty.channel.Channel;

import com.openrac.common.net.datagrams.OutgoingDatagram;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.DataPacket;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.party.MarkerBoard;
import com.openrac.server.game.party.MarkerRequest;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.relay.DropReason;
import com.openrac.server.game.relay.RelayAuthority;
import com.openrac.server.game.relay.RelayFrame;
import com.openrac.server.game.relay.RelayState;
import com.openrac.server.game.relay.RelayStats;
import com.openrac.server.game.session.Session;
import com.openrac.server.game.session.SessionMetrics.Counter;
import com.openrac.server.net.Connection;
import com.openrac.server.net.datagrams.SecureLink;
import com.openrac.server.system.constants.RelayConstants;

/**
 * Passes game traffic between a party's members, whichever way it arrived. DATA and its datagrams
 * follow the party's links unread. A relayed frame is checked first: replaceable movement draws
 * from the relay rate and may be dropped over it, while events and objects are never rate dropped.
 * Every frame draws from flood limits no game reaches, and every drop is counted and logged. This
 * class holds no state: the sender's budgets and the party's relay each have a lock of their own.
 */

public class RelayController {
    /**
     * Forwards game data along the party's links, unread.
     * @param session The session that sent the data.
     * @param target From the host, a member's session id or the broadcast target.
     * @param data The data.
     */

    public static void forward(Session session, int target, byte[] data) {
        Party party = session.getParty();

        // Data sent outside a party has nowhere to go.
        if (party == null) return;

        // Game data flows every frame, so only build the line when shown.
        if (Log.isVerbose()) Log.verbose("Data from session " + session.getId() + " to " + target + " in party " + party.getCode() + ": " + data.length + " bytes.");

        DataPacket packet = new DataPacket(session.getId(), data);

        party.getRelay().forward(session, target, member -> member.send(packet));
    }

    /**
     * Forwards game state that arrived in a datagram, over UDP where a recipient has bound it.
     * @param udp The server's datagram channel.
     * @param session The session that sent the state.
     * @param target From the host, a member's session id or the broadcast target.
     * @param state The state.
     */

    public static void forwardState(Channel udp, Session session, int target, byte[] state) {
        Party party = session.getParty();

        // State sent outside a party has nowhere to go.
        if (party == null) return;

        // State flows every frame, so only build the line when shown.
        if (Log.isVerbose())
            Log.verbose("State from session " + session.getId() + " to " + target + " in party " + party.getCode() + ": " + state.length + " bytes.");

        byte[] datagram = new OutgoingDatagram(session.getId(), state).toByteArray();
        DataPacket fallback = new DataPacket(session.getId(), state);

        party.getRelay().forward(session, target, member -> deliverState(udp, member, datagram, fallback));
    }

    /**
     * Sends game state over UDP once a member has bound an address, otherwise over TCP.
     * @param udp The server's datagram channel.
     * @param member The recipient.
     * @param datagram The encoded STATE datagram.
     * @param fallback The same state as a data packet.
     */

    private static void deliverState(Channel udp, Session member, byte[] datagram, DataPacket fallback) {
        // The hub hears how much of a player's traffic each way carries.
        if (member.getDatagrams().send(udp, datagram)) {
            member.getMetrics().count(Counter.DATAGRAMS);
            return;
        }

        member.getMetrics().count(Counter.FALLBACKS);
        member.send(fallback);
    }

    /**
     * Relays an event, an object or movement from one member to another, or to every other.
     * @param connection The connection that sent it.
     * @param session The session on that connection.
     * @param payload The packet's payload: the target, then the frame.
     */

    public static void relay(Connection connection, Session session, InputBuffer payload) {
        int target = payload.readInt();
        byte[] data = payload.readRemainingBytes();
        RelayFrame frame = new RelayFrame(session, data);
        Party party = admit(connection, session, target, frame);

        // The drop is counted and logged already.
        if (party == null) return;

        RelayStats stats = session.getRelay().getStats();

        // A host's kind from a member is counted, and dropped when enforced.
        boolean counted = frame.isHostKind() && !party.isHost(session) && RelayConstants.RELAY_AUTHORITY != RelayAuthority.OFF;

        // Counting alone lets the rollout observe before it enforces.
        if (counted) {
            stats.drop(DropReason.AUTHORITY, frame, null);

            // Only enforcing servers stop the frame here.
            if (RelayConstants.RELAY_AUTHORITY == RelayAuthority.ENFORCE) return;
        }

        // A refusal not already counted as authority is an invalid frame.
        if (!party.getRelay().relay(session, target, frame, data) && !counted) stats.drop(DropReason.INVALID, frame, null);
    }

    /**
     * Relays stamped movement, which survives a change of transport.
     * @param connection The connection that sent it, or null for a datagram, which has none to strike.
     * @param session The sending session.
     * @param link The sender's secure link, or null when it has none.
     * @param payload The envelope: the generation, the sequence, the target, then the frame.
     * @param now The receive time in nanoseconds.
     */

    public static void relayState(Connection connection, Session session, SecureLink link, InputBuffer payload, long now) {
        RelayState state = new RelayState(link, payload.readInt(), payload.readInt(), now, connection == null);
        int target = payload.readInt();
        byte[] data = payload.readRemainingBytes();
        RelayFrame frame = new RelayFrame(session, data);
        Party party = admit(connection, session, target, frame);

        // The drop is counted and logged already.
        if (party == null) return;

        DropReason reason = party.getRelay().relayState(session, target, frame, data, state);

        // A null reason means the state was delivered.
        if (reason != null) session.getRelay().getStats().drop(reason, frame, null);
    }

    /**
     * Counts a frame and checks what every frame must pass, counting each drop.
     * @param connection The connection that sent it, or null for a datagram.
     * @param session The sending session.
     * @param target Whom the frame is for.
     * @param frame The frame.
     * @return The party to relay it in, or null when it was dropped.
     */

    private static Party admit(Connection connection, Session session, int target, RelayFrame frame) {
        Party party = session.getParty();
        RelayStats stats = session.getRelay().getStats();

        stats.received(frame);

        // Data sent outside a party has nowhere to go.
        if (party == null) {
            stats.drop(DropReason.OUTSIDE, frame, null);
            return null;
        }

        // Game data flows every frame, so only build the line when shown.
        if (Log.isVerbose()) Log.verbose("Relay from session " + session.getId() + " to " + target + " in party " + party.getCode() + ": " + frame.describe() + ".");

        // The receiving game would drop it anyway.
        if (frame.isOversized()) {
            stats.drop(DropReason.SIZE, frame, null);
            return null;
        }

        DropReason limit = session.getRelay().take(frame);

        // Within the limits it goes on.
        if (limit == null) return party;

        stats.drop(limit, frame, null);

        // Over the flood limit counts as a strike, which datagrams never do.
        if (limit == DropReason.FLOOD && connection != null) connection.strike("RELAY");

        return null;
    }

    /**
     * Handles a request to place or remove a map marker.
     * @param session The session that sent it.
     * @param request The request, or null when it was malformed.
     * @param now The receive time in nanoseconds.
     */

    public static void placeMarker(Session session, MarkerRequest request, long now) {
        Party party = session.getParty();

        // Markers only travel inside a party.
        if (party == null) MarkerBoard.drop(session, -1, 0, "party");
        else party.getRelay().placeMarker(session, request, now);
    }
}
