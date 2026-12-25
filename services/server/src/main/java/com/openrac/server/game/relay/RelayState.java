package com.openrac.server.game.relay;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.relay.RelayKind;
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
     * Checks that a frame may travel as stamped state. The ordinary rules still check what it
     * says and who may say it.
     * @param frame The frame to check.
     * @return Whether the frame is movement, or a copy of an event, from the sender's own state link.
     */

    public boolean isEligible(RelayFrame frame) {
        return link != null && link == frame.getSender().getDatagrams().getSecure() && link.hasState()
                && frame.getKind() == RelayKind.TYPED && (frame.isMovement() || link.hasRepeats() && frame.isCopied())
                && frame.getLength() <= RelayConstants.MAX_STATE_BYTES;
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
         * Sends the envelope to a recipient that confirms what it got, along with what it has not
         * confirmed. Without UDP, or without an answer, each movement sample goes over TCP once.
         * @param member The receiving member.
         * @param queue What it has not confirmed of this source.
         * @param receipt What was handled of its own movement, or null for nothing yet.
         */

        public void send(Session member, RepeatQueue queue, StateBundle.Ack receipt) {
            // An away receiver's connection dropped and its slot waits.
            if (member.isAway()) {
                member.getRelay().getStats().drop(DropReason.AWAY, original, member);
                return;
            }

            queue.add(this);

            // Every datagram takes the repeats along, which is much for one copy.
            if (isCopy() && !queue.takeCopy(this)) return;

            // Without a proven path no bundle has to be built.
            boolean sent = member.getDatagrams().getSecure().sendState(() -> queue.serialize(receipt), now);

            if (sent) {
                member.getMetrics().count(Counter.DATAGRAMS);
                member.getRelay().getStats().sent(original);
                log(member, "bundle");

                // The path may be gone, which probes notice only after two seconds.
                if (!queue.isUnanswered()) return;
            }

            for (Delivery sample : queue.takeForTcp(!sent)) sample.sendFallback(member);
        }

        /**
         * Sends the envelope over UDP once that path is proven, otherwise over TCP.
         * @param member The receiving member.
         * @param recipient Its secure link.
         */

        private void sendStamped(Session member, SecureLink recipient) {
            // A datagram skips the connection's queue.
            if (recipient.sendState(() -> body, now)) {
                member.getMetrics().count(Counter.DATAGRAMS);
                member.getRelay().getStats().sent(original);
                log(member, "udp");

                return;
            }

            sendFallback(member);
        }

        /**
         * Sends the envelope over TCP.
         * @param member The receiving member.
         */

        private void sendFallback(Session member) {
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
         * @param stampedGeneration A movement generation.
         * @param stampedSequence A movement sequence.
         * @return How far the stamp is past this sample's, or -1 for an older one.
         */

        int getAge(int stampedGeneration, int stampedSequence) {
            // The counter wraps, so only differences can be compared.
            return generation == stampedGeneration ? Math.max(-1, stampedSequence - sequence) : -1;
        }

        /**
         * @return The stamped envelope.
         */

        byte[] getBody() {
            return body;
        }

        /**
         * @return Whether TCP already brings the same frame by itself.
         */

        public boolean isCopy() {
            return !original.isMovement();
        }

        /**
         * @return Whether it only saves a tick of waiting.
         */

        boolean isSpare() {
            return original.isSpare();
        }

        /**
         * @param newer A newer sample of the same source.
         * @return Whether both are of the same player's movement.
         */

        boolean isSamePlayer(Delivery newer) {
            return !isCopy() && !newer.isCopy() && original.getKey() == newer.original.getKey();
        }

        /**
         * @param newer A newer sample of the same source.
         * @return Whether that one has all this one has.
         */

        boolean isReplacedBy(Delivery newer) {
            return original.isReplacedBy(newer.original);
        }

        /**
         * @return When the sample arrived, in nanoseconds.
         */

        public long getTime() {
            return now;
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
