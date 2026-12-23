package com.openrac.server.net.packets.game.in;

import io.netty.channel.ChannelFutureListener;
import io.netty.handler.ssl.SslHandler;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.system.constants.StatusConstants;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.controllers.PartyController;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.net.Connection;
import com.openrac.server.net.discovery.OperatorPolicy;
import com.openrac.server.net.discovery.ServerListing;
import com.openrac.server.net.packets.game.out.BrowserStatusPacket;
import com.openrac.server.net.packets.game.out.PolicyStatusPacket;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.system.constants.DiscoveryConstants;

/**
 * STATUS: a single launcher query over authenticated TLS, in place of HELLO. It never opens a
 * player session or consumes a player's login challenge, and it ends the connection.
 */

public final class IncomingStatusPacket extends IncomingPacket {
    /**
     * Creates the packet, which comes before any HELLO.
     */

    public IncomingStatusPacket() {
        super(false);
    }

    /**
     * Answers with the version the launcher asks for.
     * @param connection A connection that has completed TLS and sent nothing yet.
     * @param payload The version byte.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        int version = payload.size() == 1 ? payload.readUnsignedByte() : 0;
        boolean known = version == DiscoveryConstants.STATUS_VERSION || version == StatusConstants.DETAILS_VERSION;

        // Only authenticated TLS clients sending one version byte get a reply.
        if (connection.getSession() != null || !isAuthenticated(connection) || !known) {
            connection.reject("sent invalid STATUS");
            return;
        }

        int players = SessionController.getCount();
        OperatorPolicy policy = ServerListing.getPolicy();
        OutgoingPacket reply = version == DiscoveryConstants.STATUS_VERSION ? new PolicyStatusPacket(policy, players)
                : new BrowserStatusPacket(players, PartyController.getCount(), ServerListing.createDetails());

        Log.info("Discovery status players=" + players + " hidden=" + policy.hidden() + " locked=" + policy.locked());
        connection.getContext().writeAndFlush(reply).addListener(ChannelFutureListener.CLOSE);
    }

    /**
     * @param connection The connection.
     * @return Whether its TLS handshake is done.
     */

    private static boolean isAuthenticated(Connection connection) {
        SslHandler tls = connection.getChannel().pipeline().get(SslHandler.class);

        return tls != null && tls.handshakeFuture().isSuccess();
    }
}
