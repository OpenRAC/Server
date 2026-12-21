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
        if (!session.isOn(connection.getChannel())) return;

        route(connection, session, state ? session.datagrams() : null, state, payload, System.nanoTime());
    }

    /** Called only after the UDP loop has authenticated the packet and checked its endpoint. */
    public static void datagram(Session sender, SecureDatagram link, byte[] body, long now) {
        route(null, sender, link, true, new InputBuffer(body), now);
    }

    private static void route(Connection connection, Session session, SecureDatagram link, boolean state, InputBuffer payload, long now) {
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
        if (limit != null) {
            stats.drop(limit, frame, null);
            if (limit == DropReason.FLOOD && connection != null) connection.strike("RELAY");
            return;
        }

        if (movement != null) {
            DropReason reason = party.relayState(session, target, frame, data, movement);
            if (reason != null) stats.drop(reason, frame, null);
            return;
        }

        // A host's kind from a member is counted, and dropped when enforced.
        boolean counted = frame.isHostKind() && !party.isHost(session) && Constants.RELAY_AUTHORITY != RelayAuthority.OFF;

        if (counted) {
            stats.drop(DropReason.AUTHORITY, frame, null);

            if (Constants.RELAY_AUTHORITY == RelayAuthority.ENFORCE) return;
        }

        if (!party.relay(session, target, frame, data) && !counted) stats.drop(DropReason.INVALID, frame, null);
    }
}
