package com.openrac.hub.net.packets.in;

import io.netty.channel.ChannelFutureListener;
import io.netty.handler.ssl.SslHandler;

import com.openrac.net.packets.model.Admin;
import com.openrac.hub.admin.AdminController;
import com.openrac.hub.accounts.identity.NameSnapshot;
import com.openrac.hub.Constants;
import com.openrac.hub.indexer.Ingest;
import com.openrac.hub.net.Connection;
import com.openrac.hub.net.packets.model.IncomingPacket;
import com.openrac.hub.servers.GameServer;
import com.openrac.hub.servers.ServerController;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Regions;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.ServerDetails;
import com.openrac.net.packets.out.ErrorPacket;
import com.openrac.net.packets.out.HubPacket;
import com.openrac.utils.Clock;
import com.openrac.utils.Utils;
import com.openrac.utils.logger.Log;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;

/**
 * Lists a game server that registers.
 */

public class IncomingRegisterPacket extends IncomingPacket {
    /**
     * Creates the packet; registering is how a server introduces itself.
     */

    public IncomingRegisterPacket() {
        super(false);
    }

    /**
     * Checks the registration, lists the server and answers with its id.
     * @param connection The connection that registered.
     * @param payload The register packet's payload.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        // One introduction per connection.
        if (connection.isKnown()) {
            connection.reject("sent a second registration");
            return;
        }

        String key = payload.readString();
        Regions region = Regions.get(payload.readString());
        String host = payload.readString().strip();
        int port = payload.readInt();
        int players = payload.readInt();
        // Servers from before names send none.
        String name = payload.size() > 0 ? payload.readString().strip() : "";

        // Clients name regions by code, so only a listed one.
        if (region == null) {
            connection.reject("sent an unknown region code");
            return;
        }

        // Games must draw the name, and players need a real port.
        if (host.length() > 253 || !Utils.isPrintable(host, 253) || !Utils.isPrintable(name, NetworkConstants.MAX_SERVER_NAME_LENGTH) || port < 1 || port > 65_535) {
            connection.reject("sent an invalid registration");
            return;
        }

        // A keyed hub lists only its operators' servers.
        if (!Constants.REGION_KEY.isEmpty() && !AdminController.matches(Constants.REGION_KEY, key)) {
            refuse(connection, Opcodes.Error.REGION_KEY);
            return;
        }

        // A server on the hub's own network leaves players the hub's address.
        if (host.isEmpty() && connection.getChannel().remoteAddress() instanceof InetSocketAddress remote && !isPrivate(remote.getAddress()))
            host = remote.getAddress().getHostAddress();

        // Only TLS peers can negotiate the optional service extensions.
        SslHandler tls = connection.getChannel().pipeline().get(SslHandler.class);
        boolean extended = payload.size() > 0 && tls != null && tls.handshakeFuture().isSuccess();
        int capabilities = extended ? payload.readInt() & (Admin.TELEMETRY_V1 | Admin.ACTIONS | Admin.GAME_ACTIONS | Admin.TRUST_SCORES | Admin.UI_DESCRIPTIONS | ServerDetails.CAPABILITY | NameSnapshot.CAPABILITY) : 0;
        String version = extended ? payload.readStrictString(32) : "";
        boolean official = extended && AdminController.official(payload.readStrictString(256));
        // Self-reported telemetry must never be able to create an operator audit entry.
        if (!official || (capabilities & Admin.ACTIONS) == 0) capabilities &= ~(Admin.GAME_ACTIONS | Admin.TRUST_SCORES);
        if (extended && (payload.size() != 0 || !Utils.isPrintable(version, 32) || (capabilities & Admin.TELEMETRY_V1) == 0)) {
            connection.reject("sent invalid server extensions");
            return;
        }

        GameServer server = ServerController.add(connection.getChannel(), region.name(), name, host, port, players, Clock.now());

        // The list has a bound, and the server tries again later.
        if (server == null) {
            refuse(connection, Opcodes.Error.HUB_FULL);
            return;
        }

        connection.setServer(server);
        server.negotiate(version, capabilities, official);
        HubPacket registered = new HubPacket(server.getId());
        if (extended) registered.writeInt(capabilities);

        // The result schema follows any negotiated admin mask.
        if (Ingest.current() != null) registered.writeUnsignedByte(Opcodes.RESULT_SCHEMA);

        connection.getContext().writeAndFlush(registered);
        AdminController.synchronize(server);
    }

    /**
     * Tells a server why it is refused, then closes its connection.
     * @param connection The connection that registered.
     * @param reason Why it is refused.
     */

    private void refuse(Connection connection, Opcodes.Error reason) {
        Log.warning(connection.getChannel().id().asShortText() + " was refused as a server: " + reason + ".");

        connection.getContext().writeAndFlush(new ErrorPacket(reason)).addListener(ChannelFutureListener.CLOSE);
    }

    /**
     * @param address Where a server connected from.
     * @return Whether it is this machine or a private network: loopback, LAN, link-local or IPv6 ULA.
     */

    private static boolean isPrivate(InetAddress address) {
        // IPv6 unique local addresses (fc00::/7) have no Java check of their own.
        boolean uniqueLocal = address instanceof Inet6Address && (address.getAddress()[0] & 0xFE) == 0xFC;

        return address.isLoopbackAddress() || address.isSiteLocalAddress() || address.isLinkLocalAddress() || uniqueLocal;
    }
}
