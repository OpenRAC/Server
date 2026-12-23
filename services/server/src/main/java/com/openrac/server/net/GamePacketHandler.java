package com.openrac.server.net;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.WriteBufferWaterMark;

import com.openrac.net.limits.ConnectionLimit;
import com.openrac.net.limits.RateLimit;
import com.openrac.net.netty.handlers.PacketHandler;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.server.Constants;
import com.openrac.server.Session;
import com.openrac.server.SessionRegistry;
import com.openrac.server.hub.Telemetry;
import com.openrac.server.net.packets.PacketRouter;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.party.PartyController;
import com.openrac.utils.Clock;
import com.openrac.utils.logger.Log;

import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.util.concurrent.TimeUnit;

/**
 * Handles one player's connection: it admits it, finds the class that takes each packet in the
 * {@link PacketRouter}, enforces what that packet requires, and cleans up when the connection
 * drops. Each connection gets its own instance, so its state is only touched on its event loop.
 */

public class GamePacketHandler extends PacketHandler {
    private Connection connection;
    private boolean discovery; // Set once a status request has arrived.

    /**
     * Wraps the connection as soon as the handler joins its pipeline, which can be after it is
     * active, and sets where its outbound buffer stops taking replaceable state.
     * @param ctx The channel handler context.
     */

    @Override
    public void handlerAdded(ChannelHandlerContext ctx) {
        connection = new Connection(ctx);

        ctx.channel().config().setWriteBufferWaterMark(new WriteBufferWaterMark(Constants.WRITE_LOW_WATER, Constants.WRITE_HIGH_WATER));
    }

    /**
     * Sends the relayed state held for a receiver once it reads again.
     * @param ctx The channel handler context.
     */

    @Override
    public void channelWritabilityChanged(ChannelHandlerContext ctx) {
        Session session = connection.getSession();

        // Only a session still on this connection has state held for it.
        if (session != null && session.isOn(ctx.channel()) && ctx.channel().isWritable()) session.getOutbox().drain();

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
            if (!ConnectionLimit.open(remote.getAddress(), Constants.MAX_CONNECTIONS_PER_ADDRESS)) {
                addressLimit(ctx);
                return;
            }

            connection.setAddress(remote.getAddress());
        }

        Log.info("Connection " + ctx.channel().id().asShortText() + ".");

        // A connection that never says hello would hold a socket for nothing.
        ctx.executor().schedule(() -> {
            if (connection.getSession() == null && ctx.channel().isActive()) reject(ctx, "did not say hello in time");
        }, Constants.HELLO_TIMEOUT_SECONDS, TimeUnit.SECONDS);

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

        // A session that moved to a newer connection has not gone anywhere.
        synchronized (PartyController.class) {
            if (session != null && session.isOn(ctx.channel())) {
                Telemetry.event(Admin.Kind.DISCONNECT, session, session.getParty(), session.metrics.disconnect, 0);
                SessionRegistry.remove(session);
                PartyController.dropped(session, Clock.now());
            }
        }

        // Without a hello there is only the channel to name.
        String who = session == null ? "Connection " + ctx.channel().id().asShortText() : "Session " + session.getId() + " (" + session.getName() + ")";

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
        // Ignore pipelined frames while the single status response drains.
        if (discovery) return;
        discovery = packet == Packets.STATUS;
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

        if (connection.getSession() != null && !connection.getSession().isOn(ctx.channel())) return;
        if (connection.getSession() != null) {
            if (packet == Packets.INTEGRITY) connection.getSession().touchCheck();
            else connection.getSession().touch();
        }

        RateLimit limit = incoming.getRateLimit(connection);
        if (packet == Packets.PARTY && connection.getSession().filters() && payload.size() > 0) {
            ByteBuffer buffer = payload.buffer();
            switch (Opcodes.Party.get(Byte.toUnsignedInt(buffer.get(buffer.position())))) {
                case LIST2, RESERVED, CHANNEL2, ACTION -> limit = connection.getAdmissionLimit();
                case null, default -> { }
            }
        }

        // A lost LEAVE would keep the player in a game it has already left.
        if (packet == Packets.PARTY && payload.size() > 0 && connection.getSession().getParty() != null) {
            ByteBuffer buffer = payload.buffer();
            if (Opcodes.Party.get(Byte.toUnsignedInt(buffer.get(buffer.position()))) == Opcodes.Party.LEAVE) limit = null;
        }

        // Over its rate, a packet is dropped and counts as a strike.
        if (limit != null && !limit.take()) {
            connection.strike(packet.name());
            return;
        }

        incoming.handle(connection, payload);
    }
}
