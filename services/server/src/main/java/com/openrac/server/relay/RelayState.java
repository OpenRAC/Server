package com.openrac.server.relay;

import com.openrac.net.packets.Packets;
import com.openrac.net.packets.RelayKind;
import com.openrac.net.packets.RoomChannel;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.server.Session;
import com.openrac.server.net.SecureDatagram;
import com.openrac.utils.logger.Log;

import java.nio.ByteBuffer;

/**
 * The source sequence survives a change of transport. Only the server supplies the sender id.
 * @param link The sender's secure link, or null for a legacy sender.
 * @param generation The movement generation the client stamped.
 * @param sequence The movement sequence the client stamped.
 * @param now The receive time in nanoseconds.
 * @param udp Whether the frame arrived over UDP.
 */

public record RelayState(SecureDatagram link, int generation, int sequence, long now, boolean udp) {

    /**
     * Checks that a frame may travel as stamped state. The normal relay validator still checks the compressed pad and its local seat.
     * @param frame The frame to check.
     * @return Whether the frame is replaceable player state from the sender's own state link.
     */

    public boolean eligible(RelayFrame frame) {
        return link != null && link == frame.getSender().datagrams() && link.state()
                && frame.getKind() == RelayKind.TYPED && frame.getChannel() == RoomChannel.PLAYER_STATE_STREAM
                && frame.isReplaceable() && frame.getLength() <= SecureDatagram.MAX_STATE_PAYLOAD;
    }

    /**
     * Builds each fallback envelope at most once, even for a mixed wide party.
     */

    public final class Delivery {
        private final RelayFrame original;
        private final byte[] payload;
        private final byte[] body;
        private RelayFrame fallback;
        private RelayFrame legacy;

        /**
         * Stamps the validated source once for all recipients.
         * @param frame The validated frame.
         * @param data The frame's payload.
         */

        public Delivery(RelayFrame frame, byte[] data) {
            original = frame;
            payload = data;
            body = ByteBuffer.allocate(12 + data.length).putInt(generation).putInt(sequence).putInt(frame.getSender().getId()).put(data).array();
        }

        /**
         * Chooses the downlink independently, including when the sender has already fallen back.
         * @param member The receiving member.
         * @param typed Whether the receiver's port takes typed frames.
         * @param paired Whether the receiver is a legacy half of a wide pair.
         */

        public void send(Session member, boolean typed, boolean paired) {
            SecureDatagram recipient = member.datagrams();
            String transport;

            // An away receiver's connection dropped and its slot waits.
            if (member.isAway()) {
                member.getStats().drop(DropReason.AWAY, original, member);
                return;
            }

            // Receivers that negotiated state get the stamped envelope.
            if (recipient != null && recipient.state()) {
                // A confirmed UDP path carries the envelope directly.
                if (recipient.sendState(body, now)) {
                    member.metrics.udp.increment();
                    member.getStats().sent(original);
                    transport = "udp";
                } else {
                    // Without a confirmed path the same envelope goes by TCP.
                    if (fallback == null) {
                        OutgoingPacket packet = new OutgoingPacket(Packets.RELAY_STATE.ordinal());
                        packet.writeBytes(body);
                        fallback = new RelayFrame(original.getSender(), payload, packet);
                    }
                    member.metrics.fallback.increment();
                    member.relay(fallback);
                    transport = "tcp";
                }
            } else if (paired) {
                // Legacy relays cannot identify out-of-band movement between a wide pair.
                member.getStats().drop(DropReason.COMPANION, original, member);
                return;
            } else if (typed) {
                // Ports that take typed frames get the original unchanged.
                member.relay(original);
                transport = "typed";
            } else {
                // Ports predating RELAY_KINDS only understand kind 1, without the send flags.

                // The legacy frame is built once for every such receiver.
                if (legacy == null) legacy = original.legacy(payload);
                member.relay(legacy);
                transport = "legacy";
            }

            // Skip building the line unless verbose logging is on.
            if (Log.isVerbose()) Log.verbose("Relay state gen=" + Integer.toUnsignedString(generation)
                    + " session=" + original.getSender().getId() + " to=" + member.getId() + " seq=" + Integer.toUnsignedString(sequence)
                    + " flags=" + (payload[1] & 255) + " bytes=" + body.length + " in=" + (udp ? "udp" : "tcp") + " out=" + transport + ".");
        }
    }
}
