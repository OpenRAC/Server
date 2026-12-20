package com.openrac.server.net.packets.game.in;

import com.openrac.net.packets.model.InputBuffer;
import com.openrac.server.Constants;
import com.openrac.server.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.party.Party;
import com.openrac.server.relay.DropReason;
import com.openrac.server.relay.RelayAuthority;
import com.openrac.server.relay.RelayFrame;
import com.openrac.server.relay.RelayStats;
import com.openrac.utils.logger.Log;

/**
 * Relays game data from one member to another, or to every other. The relay validates supported game
 * payloads before forwarding. Replaceable movement draws from the relay rate and may be
 * dropped over it, while events and objects are never rate dropped. Every frame draws from flood
 * limits no game reaches, and every drop is counted and logged.
 */

public class IncomingRelayPacket extends IncomingPacket {
    /**
     * Creates the packet. Its limits depend on what it carries, so it checks them itself.
     */

    public IncomingRelayPacket() {
        super(true);
    }

    /**
     * Relays the data to one member or to every other.
     * @param connection The connection that sent the data.
     * @param payload The relay packet's payload.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        int target = payload.readInt();
        byte[] data = payload.readRemainingBytes();

        Session session = connection.getSession();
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

        // Only a broken or hostile client gets past these: struck.
        if (!connection.getRelayFloodLimit().take() || !connection.getRelayBytesLimit().take(frame.getLength())) {
            stats.drop(DropReason.FLOOD, frame, null);
            connection.strike("RELAY");
            return;
        }

        // Movement over its rate is replaced by the next anyway.
        if (frame.isReplaceable() && !connection.getRelayLimit().take()) {
            stats.drop(DropReason.RATE, frame, null);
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
