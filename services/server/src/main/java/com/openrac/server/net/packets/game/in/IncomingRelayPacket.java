package com.openrac.server.net.packets.game.in;

import com.openrac.net.packets.model.InputBuffer;
import com.openrac.server.Constants;
import com.openrac.server.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.SecureDatagram;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.party.Party;
import com.openrac.server.relay.DropReason;
import com.openrac.server.relay.RelayAuthority;
import com.openrac.server.relay.RelayFrame;
import com.openrac.server.relay.RelayState;
import com.openrac.server.relay.RelayStats;
import com.openrac.utils.logger.Log;

/**
 * Relays game data from one member to another, or to every other. The relay validates supported game
 * payloads before forwarding. Replaceable movement draws from the relay rate and may be
 * dropped over it, while events and objects are never rate dropped. Every frame draws from flood
 * limits no game reaches, and every drop is counted and logged.
 */

public class IncomingRelayPacket extends IncomingPacket {
    private final boolean state;

    /**
     * Creates the packet. Its limits depend on what it carries, so it checks them itself.
     * @param state Whether it carries replaceable movement state instead of events.
     */

    public IncomingRelayPacket(boolean state) {
        super(true);
        this.state = state;
    }

    /**
     * Relays the data to one member or to every other.
     * @param connection The connection that sent the data.
     * @param payload The relay packet's payload.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        Session session = connection.getSession();

        // A superseded connection must not relay for the session.
        if (!session.isOn(connection.getChannel())) return;

        route(connection, session, state ? session.datagrams() : null, state, payload, System.nanoTime());
    }

    /**
     * Relays state that arrived over UDP. Called only after the UDP loop has authenticated the packet and checked its endpoint.
     * @param sender The sending session.
     * @param link The sender's secure link.
     * @param body The decrypted state envelope.
     * @param now The receive time in nanoseconds.
     */

    public static void datagram(Session sender, SecureDatagram link, byte[] body, long now) {
        route(null, sender, link, true, new InputBuffer(body), now);
    }

    /**
     * Validates one relayed frame, counts every drop and forwards the rest. A null connection means the frame came over UDP.
     * @param connection The sending connection, or null for a datagram.
     * @param session The sending session.
     * @param link The secure link for state frames, else null.
     * @param state Whether the frame is replaceable movement state.
     * @param payload The packet payload.
     * @param now The receive time in nanoseconds.
     */

    private static void route(Connection connection, Session session, SecureDatagram link, boolean state, InputBuffer payload, long now) {

        // Only state frames carry the stamp that makes them replaceable.
        RelayState movement = state ? new RelayState(link, payload.readInt(), payload.readInt(), now, connection == null) : null;
        int target = payload.readInt();
        byte[] data = payload.readRemainingBytes();

        Party party = session.getParty();
        RelayFrame frame = new RelayFrame(session, data);
        RelayStats stats = session.getStats();

        stats.received(frame);

        // Data sent outside a party has nowhere to go.
        if (party == null) {
            stats.drop(DropReason.OUTSIDE, frame, null);
            return;
        }

        // Game data flows every frame, so only build the line when shown.
        if (Log.isVerbose()) Log.verbose("Relay from session " + session.getId() + " to " + target + " in party " + party.getCode() + ": " + frame.describe() + ".");

        // The receiving game would drop it anyway.
        if (frame.isOversized()) {
            stats.drop(DropReason.SIZE, frame, null);
            return;
        }

        DropReason limit = session.limitRelay(frame);

        // Over a limit the frame is dropped, and a flood counts as a strike.
        if (limit != null) {
            stats.drop(limit, frame, null);

            // Datagrams have no connection to strike.
            if (limit == DropReason.FLOOD && connection != null) connection.strike("RELAY");
            return;
        }

        // State frames take their own delivery path with a stamped envelope.
        if (movement != null) {
            DropReason reason = party.relayState(session, target, frame, data, movement);

            // A null reason means the state was delivered.
            if (reason != null) stats.drop(reason, frame, null);
            return;
        }

        // A host's kind from a member is counted, and dropped when enforced.
        boolean counted = frame.isHostKind() && !party.isHost(session) && Constants.RELAY_AUTHORITY != RelayAuthority.OFF;

        // Counting alone lets the rollout observe before it enforces.
        if (counted) {
            stats.drop(DropReason.AUTHORITY, frame, null);

            // Only enforcing servers stop the frame here.
            if (Constants.RELAY_AUTHORITY == RelayAuthority.ENFORCE) return;
        }

        // A refusal not already counted as authority is an invalid frame.
        if (!party.relay(session, target, frame, data) && !counted) stats.drop(DropReason.INVALID, frame, null);
    }
}
