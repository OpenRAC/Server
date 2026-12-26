package com.openrac.server.controllers;

import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;

import com.openrac.common.net.datagrams.Datagrams;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.relay.StateBundle;
import com.openrac.server.game.session.DatagramPath;
import com.openrac.server.game.session.Session;
import com.openrac.server.game.voice.VoiceRouter;
import com.openrac.server.net.datagrams.SecureHeader;
import com.openrac.server.net.datagrams.SecureLink;

import java.net.InetSocketAddress;
import java.util.concurrent.TimeUnit;

/**
 * Finds whose datagram arrived on the one UDP socket and hands its contents on. A plain one names
 * its session and carries the token the session was given over TCP; an encrypted one proves its
 * sender by its tag. Anything else is dropped without an answer or a strike, so forged datagrams
 * can never close a real session. Everything here runs on a datagram loop.
 */

public class DatagramController {
    /**
     * Checks a plain datagram's session and token, binds its sender, then handles its kind.
     * @param udp The server's datagram channel.
     * @param sender Where the datagram came from.
     * @param payload The datagram's bytes.
     */

    public static void receive(Channel udp, InetSocketAddress sender, InputBuffer payload) {
        Session session = SessionController.get(payload.readInt());
        long token = payload.readLong();
        Datagrams kind = Datagrams.get(payload.readUnsignedByte());

        // Only the session's own client was told its token.
        if (session == null || session.getDatagrams().getToken() != token) {
            drop("a datagram for an unknown session or token");
            return;
        }

        // A kind we never defined is not this protocol.
        if (kind == null) {
            drop("a datagram of an unknown kind");
            return;
        }

        session.getPresence().touch();
        bind(session, sender);

        switch (kind) {
            // Binding the sender is all a keepalive asks for.
            case BIND -> {}
            case STATE -> receiveState(udp, session, payload);
        }
    }

    /**
     * Points the session's datagrams at the sender, logging a first bind or a move.
     * @param session The session the datagram proved itself for.
     * @param sender Where the datagram came from.
     */

    private static void bind(Session session, InetSocketAddress sender) {
        DatagramPath path = session.getDatagrams();
        boolean bound = path.isBound();

        // NAT may move the port, so a new sender rebinds the session.
        if (path.bind(sender, System.nanoTime())) Log.info("UDP bind session=" + session.getId() + " moved=" + bound + ".");
    }

    /**
     * Forwards plain game state, within the session's rate.
     * @param udp The server's datagram channel.
     * @param session The session that sent the state.
     * @param payload The rest of the datagram.
     */

    private static void receiveState(Channel udp, Session session, InputBuffer payload) {
        // Over its rate, state is dropped and never counted against the session.
        if (!takeState(session)) return;

        int target = payload.readInt();
        byte[] state = payload.readRemainingBytes();

        ForwardController.forwardState(udp, session, target, state);
    }

    /**
     * Charges each state datagram before decoding its samples.
     * @param session The authenticated sender.
     * @return Whether it has room for this datagram.
     */

    private static boolean takeState(Session session) {
        // A repeat still costs one datagram to read.
        if (session.getDatagrams().take()) return true;

        session.getRelay().getStats().reject(session, "UDP", "RATE");
        drop("state over session " + session.getId() + "'s rate");
        return false;
    }

    /**
     * Handles one encrypted datagram. Only authenticated, strictly newer binds move an endpoint,
     * and media never changes it.
     * @param udp The server's datagram channel.
     * @param from The sender's address.
     * @param wire The raw datagram, which stays the caller's.
     * @param now The receive time in nanoseconds.
     */

    public static void receiveSecure(Channel udp, InetSocketAddress from, ByteBuf wire, long now) {
        SecureHeader header = SecureHeader.read(wire);

        // Garbage goes before any lookup or cryptographic work.
        if (header == null) return;

        Session sender = SessionController.get(header.session());
        SecureLink link = sender == null ? null : sender.getDatagrams().getSecure();

        // Its session is gone, or it was sent over an older link.
        if (link == null || sender.isAway() || !link.isFor(header)) return;

        // Leave room for the authenticated sender ahead of the voice payload.
        int offset = header.kind() == Opcodes.Datagram.VOICE ? Integer.BYTES : 0;
        int length = wire.readableBytes() - NetworkConstants.SECURE_DATAGRAM_OVERHEAD;
        ByteBuf body = udp.alloc().heapBuffer(length + offset, length + offset).writerIndex(offset);

        try {
            // The connection may have been replaced while this was decrypted.
            if (link.open(header, wire, body) && link == sender.getDatagrams().getSecure()) route(udp, from, sender, link, header, body, now);
        } finally {
            body.release();
        }
    }

    /**
     * Hands an authentic datagram on by its kind.
     * @param udp The server's datagram channel.
     * @param from The sender's address.
     * @param sender The session that sent it.
     * @param link The session's link.
     * @param header The datagram's header.
     * @param body The plain body, behind the room left for a voice frame's sender.
     * @param now The receive time in nanoseconds.
     */

    private static void route(Channel udp, InetSocketAddress from, Session sender, SecureLink link, SecureHeader header, ByteBuf body, long now) {
        // Only a bind may come from a new address.
        if (header.kind() == Opcodes.Datagram.BIND) {
            link.bind(udp, from, header.sequence(), body.getByte(0), now);
            return;
        }

        // Media never moves the endpoint, nor outlives its bind.
        if (!link.isBoundTo(from, now)) {
            sender.getRelay().getStats().reject(sender, "UDP", "binding");
            return;
        }

        // Movement and probes share a kind.
        if (header.kind() == Opcodes.Datagram.STATE) {
            // Probes have their own interval for keeping the path alive.
            if (body.readableBytes() != NetworkConstants.PROBE_LENGTH && !takeState(sender)) return;

            routeState(udp, sender, link, copy(body), now);
            return;
        }

        // A campaign's input is one message of its party.
        if (header.kind() == Opcodes.Datagram.INPUT) {
            // Its own rate is counted with that of TCP.
            if (takeState(sender)) RelayController.relayInput(sender, copy(body));

            return;
        }

        // A microphone left open must not flood the party.
        if (!link.takeVoice(now)) {
            sender.getRelay().getStats().reject(sender, "UDP", "voice-or-rate");
            return;
        }

        sender.getPresence().touch();
        body.setInt(0, sender.getId());
        VoiceRouter.route(udp, sender, link, body, now);
    }

    /**
     * Answers a path probe, or relays the movement inside an envelope.
     * @param udp The server's datagram channel.
     * @param sender The session that sent it.
     * @param link The session's link.
     * @param state The decrypted body.
     * @param now The receive time in nanoseconds.
     */

    private static void routeState(Channel udp, Session sender, SecureLink link, byte[] state, long now) {
        // An envelope is always longer than a probe.
        if (state.length != NetworkConstants.PROBE_LENGTH) {
            // Probes come from the client's network thread, even while the game hangs.
            sender.getPresence().touch();

            // No generation is zero, so a zero starts a bundle.
            if (link.hasRepeats() && StateBundle.isBundle(state)) {
                // A console's bots share one stream.
                if (StateBundle.isOfBots(state)) RelayController.relayBots(sender, udp, state, now);
                else RelayController.relayBundle(sender, link, state, now);

                return;
            }

            RelayController.relayState(null, sender, link, new InputBuffer(state), now);
            return;
        }

        long roundTrip = link.probe(udp, state, now);

        // Echo timing includes the client's probe scheduling interval.
        if (roundTrip >= 0) sender.getMetrics().echo((int) TimeUnit.NANOSECONDS.toMillis(roundTrip));
    }

    /**
     * @param body A decrypted body.
     * @return Its bytes, as movement outlives the buffer.
     */

    private static byte[] copy(ByteBuf body) {
        byte[] bytes = new byte[body.readableBytes()];
        body.readBytes(bytes);
        return bytes;
    }

    /**
     * Notes a dropped datagram on the debug log, never above it.
     * @param what What was dropped.
     */

    private static void drop(String what) {
        Log.debug("Dropped " + what + ".");
    }
}
