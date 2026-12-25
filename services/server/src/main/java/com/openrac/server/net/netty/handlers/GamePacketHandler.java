package com.openrac.server.net.netty.handlers;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.WriteBufferWaterMark;

import com.openrac.common.net.limits.ConnectionLimit;
import com.openrac.common.net.limits.RateLimit;
import com.openrac.common.net.netty.handlers.PacketHandler;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.events.EventKind;
import com.openrac.common.utils.Clock;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.controllers.PartyController;
import com.openrac.server.controllers.ResumeController;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.controllers.TelemetryController;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.PacketRouter;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.system.constants.ConnectionConstants;

import java.net.InetSocketAddress;
import java.util.concurrent.TimeUnit;

/**
 * Handles one player's connection: it admits it, finds the class that takes each packet in the
 * {@link PacketRouter}, enforces what that packet requires, and cleans up when the connection
 * drops. Each connection gets its own instance, so its state is only touched on its event loop; a
 * drop holds the membership lock, the monitor of {@link PartyController}.
 */

public class GamePacketHandler extends PacketHandler {
    private Connection connection;
    private boolean answered; // Set once a status or download request has arrived.

    /**
     * Wraps the connection as soon as the handler joins its pipeline, which can be after it is
     * active, and sets where its outbound buffer stops taking replaceable state.
     * @param ctx The channel handler context.
     */

    @Override
    public void handlerAdded(ChannelHandlerContext ctx) {
        connection = new Connection(ctx);

        ctx.channel().config().setWriteBufferWaterMark(new WriteBufferWaterMark(ConnectionConstants.WRITE_LOW_WATER, ConnectionConstants.WRITE_HIGH_WATER));
    }

    /**
     * Sends the relayed state held for a receiver once it reads again.
     * @param ctx The channel handler context.
     */

    @Override
    public void channelWritabilityChanged(ChannelHandlerContext ctx) {
        Session session = connection.getSession();

        // A map file goes on once the player took the last pieces.
        if (connection.getDownload() != null) connection.getDownload().pump();

        // Only a session still on this connection has state held for it.
        if (session != null && session.isOn(ctx.channel()) && ctx.channel().isWritable()) session.getRelay().drain();

        ctx.fireChannelWritabilityChanged();
    }

    /**
     * Admits a new connection within its address's limit and gives it a deadline to say hello.
     * @param ctx The channel handler context.
     */

    @Override
    public void channelActive(ChannelHandlerContext ctx) {
        // Only network connections have an address to count against.
        if (ctx.channel().remoteAddress() instanceof InetSocketAddress remote) {
            // One address cannot take every connection the server has.
            if (!ConnectionLimit.open(remote.getAddress(), ConnectionConstants.MAX_CONNECTIONS_PER_ADDRESS)) {
                addressLimit(ctx);
                return;
            }

            connection.setAddress(remote.getAddress());
        }

        Log.info("Connection " + ctx.channel().id().asShortText() + ".");

        // A connection that never says hello would hold a socket for nothing.
        ctx.executor().schedule(() -> {
            // Its session, its departure or a download's own deadline settles it.
            if (connection.getSession() == null && connection.getDownload() == null && ctx.channel().isActive()) reject(ctx, "did not say hello in time");
        }, ConnectionConstants.HELLO_TIMEOUT_SECONDS, TimeUnit.SECONDS);

        ctx.fireChannelActive();
    }

    /**
     * Takes a dropped connection out of its party.
     * @param ctx The channel handler context.
     */

    @Override
    public void channelInactive(ChannelHandlerContext ctx) {
        Session session = connection.getSession();

        // A refused connection never counted against its address.
        if (connection.getAddress() != null) ConnectionLimit.close(connection.getAddress());

        synchronized (PartyController.class) {
            // A session that moved to a newer connection has not gone anywhere.
            if (session != null && session.isOn(ctx.channel())) {
                TelemetryController.logEvent(EventKind.DISCONNECT, session, session.getParty(), session.getMetrics().getDisconnect(), 0);
                SessionController.remove(session);
                ResumeController.suspend(session, Clock.now());
            }
        }

        // Without a hello there is only the channel to name.
        String who = session == null ? "Connection " + ctx.channel().id().asShortText() : SessionController.describe(session);

        Log.info(who + " disconnected.");

        ctx.fireChannelInactive();
    }

    /**
     * Looks up the packet, checks what it requires and hands it its payload.
     * @param ctx The channel handler context.
     * @param packet The packet id as an enum.
     * @param payload The rest of the packet.
     */

    @Override
    protected void route(ChannelHandlerContext ctx, Packets packet, InputBuffer payload) {
        // Ignore pipelined frames while the single answer drains.
        if (answered) return;

        answered = packet == Packets.STATUS || packet == Packets.MAPS && connection.getSession() == null;

        IncomingPacket incoming = PacketRouter.getGame(packet);

        // Server-only packets and the hub's have no business on a player's connection.
        if (incoming == null) {
            reject(ctx, "sent " + packet + ", which a game server does not take from players");
            return;
        }

        // Everything but the greeting needs a session first.
        if (incoming.isStrict() && connection.getSession() == null) {
            reject(ctx, "sent " + packet + " before hello");
            return;
        }

        Session session = connection.getSession();

        // A newer connection speaks for the session now.
        if (session != null && !session.isOn(ctx.channel())) return;

        // A data check is answered even by a client whose game hangs.
        if (packet == Packets.INTEGRITY) session.getPresence().touchCheck();
        else if (session != null) session.getPresence().touch();

        RateLimit limit = incoming.getRateLimit(connection, payload);

        // Over its rate, a packet is dropped and counts as a strike.
        if (limit != null && !limit.take()) {
            connection.strike(packet.name());
            return;
        }

        incoming.handle(connection, payload);
    }
}
