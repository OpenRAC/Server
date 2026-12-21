package com.openrac.server.relay;

import com.openrac.net.packets.Packets;
import com.openrac.net.packets.RelayKind;
import com.openrac.net.packets.RoomChannel;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.server.Session;
import com.openrac.server.net.SecureDatagram;
import com.openrac.utils.logger.Log;

import java.nio.ByteBuffer;

/** The source sequence survives a change of transport. Only the server supplies the sender id. */
public record RelayState(SecureDatagram link, int generation, int sequence, long now, boolean udp) {
    /** The normal relay validator still checks the compressed pad and its local seat. */
    public boolean eligible(RelayFrame frame) {
        return link != null && link == frame.getSender().datagrams() && link.state()
                && frame.getKind() == RelayKind.TYPED && frame.getChannel() == RoomChannel.PLAYER_STATE_STREAM
                && frame.isReplaceable() && frame.getLength() <= SecureDatagram.MAX_STATE_PAYLOAD;
    }

    /** Build each fallback envelope at most once, even for a mixed wide party. */
    public final class Delivery {
        private final RelayFrame original;
        private final byte[] payload;
        private final byte[] body;
        private RelayFrame fallback;
        private RelayFrame legacy;

        /** Stamp the validated source once for all recipients. */
        public Delivery(RelayFrame frame, byte[] data) {
            original = frame;
            payload = data;
            body = ByteBuffer.allocate(12 + data.length).putInt(generation).putInt(sequence).putInt(frame.getSender().getId()).put(data).array();
        }

        /** Choose the downlink independently, including when the sender has already fallen back. */
        public void send(Session member, boolean typed, boolean paired) {
            SecureDatagram recipient = member.datagrams();
            String transport;
            if (member.isAway()) {
                member.getStats().drop(DropReason.AWAY, original, member);
                return;
            }
            if (recipient != null && recipient.state()) {
                if (recipient.sendState(body, now)) {
                    member.getStats().sent(original);
                    transport = "udp";
                } else {
                    if (fallback == null) {
                        OutgoingPacket packet = new OutgoingPacket(Packets.RELAY_STATE.ordinal());
                        packet.writeBytes(body);
                        fallback = new RelayFrame(original.getSender(), payload, packet);
                    }
                    member.relay(fallback);
                    transport = "tcp";
                }
            } else if (paired) {
                // Legacy relays cannot identify out-of-band movement between a wide pair.
                member.getStats().drop(DropReason.COMPANION, original, member);
                return;
            } else if (typed) {
                member.relay(original);
                transport = "typed";
            } else {
                // Ports predating RELAY_KINDS only understand kind 1, without the send flags.
                if (legacy == null) legacy = original.legacy(payload);
                member.relay(legacy);
                transport = "legacy";
            }
            if (Log.isVerbose()) Log.verbose("Relay state gen=" + Integer.toUnsignedString(generation)
                    + " session=" + original.getSender().getId() + " to=" + member.getId() + " seq=" + Integer.toUnsignedString(sequence)
                    + " flags=" + (payload[1] & 255) + " bytes=" + body.length + " in=" + (udp ? "udp" : "tcp") + " out=" + transport);
        }
    }
}
