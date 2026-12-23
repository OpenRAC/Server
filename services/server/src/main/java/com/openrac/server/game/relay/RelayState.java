package com.openrac.server.game.relay;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.relay.RelayKind;
import com.openrac.common.net.packets.model.relay.RoomChannel;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.session.Session;
import com.openrac.server.game.session.SessionMetrics.Counter;
import com.openrac.server.net.datagrams.SecureLink;
import com.openrac.server.system.constants.RelayConstants;

import java.nio.ByteBuffer;

/**
 * The stamp on a movement frame. The sender counts its own frames, so the count goes on when it
 * changes transport; who sent it is only ever the server's word.
 * @param link The sender's secure link, or null for a legacy sender.
 * @param generation The movement generation the client stamped.
 * @param sequence The movement sequence the client stamped.
 * @param now The receive time in nanoseconds.
 * @param udp Whether the frame arrived over UDP.
 */

public record RelayState(SecureLink link, int generation, int sequence, long now, boolean udp) {
    /**
     * Checks that a frame may travel as stamped state. The ordinary rules still check the
     * compressed pad and its local seat.
     * @param frame The frame to check.
     * @return Whether the frame is replaceable player state from the sender's own state link.
     */

    public boolean isEligible(RelayFrame frame) {
        return link != null && link == frame.getSender().getDatagrams().getSecure() && link.hasState()
                && frame.getKind() == RelayKind.TYPED && frame.getChannel() == RoomChannel.PLAYER_STATE_STREAM
                && frame.isReplaceable() && frame.getLength() <= RelayConstants.MAX_STATE_BYTES;
    }

    /**
     * Sends one frame to each recipient in the best form it reads. Each form is built once, even
     * for a wide party of mixed clients.
     */

    public final class Delivery {
        private final RelayFrame original;
        private final byte[] payload;
        private final byte[] body; // The stamped envelope.
        private RelayFrame fallback;
        private RelayFrame legacy;

        /**
         * Stamps the frame with its sender once for all recipients.
         * @param frame The validated frame.
         * @param data The frame's payload.
         */

        public Delivery(RelayFrame frame, byte[] data) {
            original = frame;
            payload = data;
            body = ByteBuffer.allocate(NetworkConstants.STATE_HEADER + data.length)
                    .putInt(generation).putInt(sequence).putInt(frame.getSender().getId()).put(data).array();
        }

        /**
         * Picks the way down for one recipient, whichever way the frame came up.
         * @param member The receiving member.
         * @param typed Whether the receiver's port takes typed frames.
         * @param paired Whether the frame belongs between the halves of a wide publication.
         */

        public void send(Session member, boolean typed, boolean paired) {
            SecureLink recipient = member.getDatagrams().getSecure();

            // An away receiver's connection dropped and its slot waits.
            if (member.isAway()) {
                member.getRelay().getStats().drop(DropReason.AWAY, original, member);
                return;
            }

            // Receivers that negotiated state get the stamped envelope.
            if (recipient != null && recipient.hasState()) {
                sendStamped(member, recipient);
                return;
            }

            // Legacy relays cannot identify out-of-band movement between a wide pair.
            if (paired) {
                member.getRelay().getStats().drop(DropReason.COMPANION, original, member);
                return;
            }

            // Ports that take typed frames get the original unchanged.
            member.getRelay().submit(typed ? original : getLegacy());
            log(member, typed ? "typed" : "legacy");
        }

        /**
         * Sends the envelope over UDP once that path is proven, otherwise over TCP.
         * @param member The receiving member.
         * @param recipient Its secure link.
         */

        private void sendStamped(Session member, SecureLink recipient) {
            // A datagram skips the connection's queue.
            if (recipient.sendState(body, now)) {
                member.getMetrics().count(Counter.DATAGRAMS);
                member.getRelay().getStats().sent(original);
                log(member, "udp");

                return;
            }

            member.getMetrics().count(Counter.FALLBACKS);
            member.getRelay().submit(getFallback());
            log(member, "tcp");
        }

        /**
         * Notes how a frame went out.
         * @param member The receiving member.
         * @param transport The form it was sent in.
         */

        private void log(Session member, String transport) {
            // Skip building the line unless verbose logging is on.
            if (Log.isVerbose()) Log.verbose("Relay state gen=" + Integer.toUnsignedString(generation)
                    + " session=" + original.getSender().getId() + " to=" + member.getId() + " seq=" + Integer.toUnsignedString(sequence)
                    + " flags=" + Byte.toUnsignedInt(payload[1]) + " bytes=" + body.length + " in=" + (udp ? "udp" : "tcp") + " out=" + transport + ".");
        }

        /**
         * @return The envelope as a packet, for state links without a proven UDP path.
         */

        private RelayFrame getFallback() {
            // It is built for the first receiver that needs it.
            if (fallback == null) {
                OutgoingPacket packet = new OutgoingPacket(Packets.RELAY_STATE.ordinal());

                packet.writeBytes(body);
                fallback = new RelayFrame(original.getSender(), payload, packet);
            }

            return fallback;
        }

        /**
         * @return The frame without its send flags, for ports that only know plain room packets.
         */

        private RelayFrame getLegacy() {
            // It is built for the first receiver that needs it.
            if (legacy == null) legacy = original.createLegacy(payload);

            return legacy;
        }
    }
}
