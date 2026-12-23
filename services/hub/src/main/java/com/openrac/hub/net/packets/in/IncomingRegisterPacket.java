package com.openrac.hub.net.packets.in;

import io.netty.channel.ChannelFutureListener;
import io.netty.handler.ssl.SslHandler;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.servers.Regions;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.net.packets.out.HubPacket;
import com.openrac.common.system.constants.AdminConstants;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.system.constants.ResultConstants;
import com.openrac.common.utils.Clock;
import com.openrac.common.utils.Utils;
import com.openrac.common.utils.logger.Log;
import com.openrac.hub.controllers.CredentialController;
import com.openrac.hub.controllers.PolicyController;
import com.openrac.hub.controllers.RankingController;
import com.openrac.hub.controllers.ServerController;
import com.openrac.hub.model.GameServer;
import com.openrac.hub.net.Connection;
import com.openrac.hub.net.packets.model.IncomingPacket;
import com.openrac.hub.system.constants.ServerConstants;
import com.openrac.hub.utils.Secrets;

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
        if (host.length() > ServerConstants.MAX_HOST_LENGTH || !Utils.isPrintable(host, ServerConstants.MAX_HOST_LENGTH)
                || !Utils.isPrintable(name, NetworkConstants.MAX_SERVER_NAME_LENGTH) || port < 1 || port > NetworkConstants.MAX_PORT) {
            connection.reject("sent an invalid registration");
            return;
        }

        // A keyed hub lists only its operators' servers.
        if (!ServerConstants.REGION_KEY.isEmpty() && !Secrets.matches(ServerConstants.REGION_KEY, key)) {
            refuse(connection, Opcodes.Error.REGION_KEY);
            return;
        }

        Extensions extensions = readExtensions(connection, payload);

        // Telemetry is what every other extension builds on.
        if (extensions == null) {
            connection.reject("sent invalid server extensions");
            return;
        }

        list(connection, ServerController.add(connection.getChannel(), region.name(), name, resolveHost(connection, host), port, players, Clock.now()),
                extensions);
    }

    /**
     * Answers a server with its id, then sends it the current rules.
     * @param connection The connection that registered.
     * @param server Its entry in the list, or null when there was no room.
     * @param extensions What this hub grants it.
     */

    private static void list(Connection connection, GameServer server, Extensions extensions) {
        // The list has a bound, and the server tries again later.
        if (server == null) {
            refuse(connection, Opcodes.Error.HUB_FULL);
            return;
        }

        connection.setServer(server);
        server.negotiate(extensions.version, extensions.capabilities, extensions.official);
        connection.getContext().writeAndFlush(createAnswer(server, extensions));
        PolicyController.synchronize(server);
    }

    /**
     * Reads the optional service extensions, which only TLS peers can negotiate.
     * @param connection The connection that registered.
     * @param payload The rest of the packet.
     * @return What this hub grants of them, or null when they are invalid.
     */

    private static Extensions readExtensions(Connection connection, InputBuffer payload) {
        SslHandler tls = connection.getChannel().pipeline().get(SslHandler.class);

        // An older server, or one without TLS, only gets listed.
        if (payload.size() == 0 || tls == null || !tls.handshakeFuture().isSuccess()) return new Extensions(false, "", 0, false);

        int capabilities = payload.readInt() & ServerConstants.CAPABILITIES;
        String version = payload.readStrictString(ServerConstants.MAX_VERSION_LENGTH);
        boolean official = CredentialController.isOfficial(payload.readStrictString(ServerConstants.MAX_CREDENTIAL_LENGTH));

        // Self-reported telemetry must never be able to create an operator audit entry.
        if (!official || (capabilities & AdminConstants.ACTIONS) == 0) capabilities &= ~ServerConstants.MODERATION_CAPABILITIES;

        boolean valid = payload.size() == 0 && Utils.isPrintable(version, ServerConstants.MAX_VERSION_LENGTH)
                && (capabilities & AdminConstants.TELEMETRY_V1) != 0;

        return valid ? new Extensions(true, version, capabilities, official) : null;
    }

    /**
     * @param connection The connection that registered.
     * @param host The address it asks for, or empty.
     * @return The address to list, empty for a server on the hub's own network, which leaves players the hub's address.
     */

    private static String resolveHost(Connection connection, String host) {
        // A server may leave its address to the hub.
        if (host.isEmpty() && connection.getChannel().remoteAddress() instanceof InetSocketAddress remote && !isPrivate(remote.getAddress()))
            return remote.getAddress().getHostAddress();

        return host;
    }

    /**
     * @param server The listed server.
     * @param extensions What it negotiated.
     * @return Its id, then what the hub grants and takes.
     */

    private static HubPacket createAnswer(GameServer server, Extensions extensions) {
        HubPacket answer = new HubPacket(server.getId());

        // An older server reads nothing after its id.
        if (extensions.negotiated) answer.writeInt(extensions.capabilities);

        // The result schema follows any negotiated admin mask.
        if (RankingController.isActive()) answer.writeUnsignedByte(ResultConstants.RESULT_SCHEMA);

        return answer;
    }

    /**
     * Tells a server why it is refused, then closes its connection.
     * @param connection The connection that registered.
     * @param reason Why it is refused.
     */

    private static void refuse(Connection connection, Opcodes.Error reason) {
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

    /**
     * The service extensions one registration negotiated.
     * @param negotiated Whether the server sent any.
     * @param version The release it runs.
     * @param capabilities The registration bits this hub grants.
     * @param official Whether it proved to be the operator's.
     */

    private record Extensions(boolean negotiated, String version, int capabilities, boolean official) {}
}
