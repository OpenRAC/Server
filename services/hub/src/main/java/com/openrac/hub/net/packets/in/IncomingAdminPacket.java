package com.openrac.hub.net.packets.in;

import io.netty.channel.Channel;
import io.netty.handler.ssl.SslHandler;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.admin.AdminCommand;
import com.openrac.common.net.packets.model.admin.AdminOpcode;
import com.openrac.common.net.packets.model.admin.AdminReply;
import com.openrac.common.net.packets.model.menus.UiMenuRequest;
import com.openrac.common.net.packets.model.menus.UiMenus;
import com.openrac.common.net.packets.model.moderation.GameAction;
import com.openrac.common.net.packets.model.players.NameRemoval;
import com.openrac.common.net.packets.model.servers.ServerReport;
import com.openrac.common.net.packets.model.social.SocialRequest;
import com.openrac.common.net.packets.model.web.WebRequest;
import com.openrac.common.net.packets.out.AdminPacket;
import com.openrac.common.system.constants.AdminConstants;
import com.openrac.common.system.constants.IdentityConstants;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.hub.controllers.CommandController;
import com.openrac.hub.controllers.CredentialController;
import com.openrac.hub.controllers.DirectoryController;
import com.openrac.hub.controllers.NetworkController;
import com.openrac.hub.controllers.SubmissionController;
import com.openrac.hub.controllers.TelemetryController;
import com.openrac.hub.model.GameServer;
import com.openrac.hub.net.Connection;
import com.openrac.hub.net.packets.model.IncomingPacket;
import com.openrac.hub.system.constants.AdminLinkConstants;

import java.nio.BufferUnderflowException;
import java.util.function.Consumer;

/**
 * The private link: the API signs in and asks, and registered game servers report. It keeps signed
 * administrator requests separate from untrusted telemetry.
 */

public final class IncomingAdminPacket extends IncomingPacket {
    /**
     * Creates the packet; BEGIN precedes identification on a new TLS channel.
     */

    public IncomingAdminPacket() {
        super(false);
    }

    /**
     * Reads the opcode and runs it for whoever the connection is.
     * @param connection The peer sending a control message.
     * @param payload One frame.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        SslHandler tls = connection.getChannel().pipeline().get(SslHandler.class);

        // Legacy transport never carries administrative traffic.
        if (tls == null || !tls.handshakeFuture().isSuccess() || connection.isGuest() || !connection.getFragmentLimit().take())
            throw new BufferUnderflowException();

        AdminOpcode opcode = AdminOpcode.read(payload);

        try {
            // The same opcodes mean different things on each kind of link.
            if (connection.getServer() != null) handleServer(connection, payload, opcode);
            else if (connection.isAdministrator()) handleRequest(connection, payload, opcode);
            else handleHandshake(connection, payload, opcode);
        } catch (RuntimeException malformed) {
            connection.reject("sent an invalid administrative message");
        }
    }

    /**
     * Lets the API in once it signs a challenge. The hello deadline bounds how long that may take.
     * @param connection The connection.
     * @param payload The rest of the frame.
     * @param opcode BEGIN or PROOF.
     */

    private void handleHandshake(Connection connection, InputBuffer payload, AdminOpcode opcode) {
        // The first frame only asks for a challenge.
        if (opcode == AdminOpcode.BEGIN && !connection.hasChallenge() && payload.size() == 0) {
            connection.getChannel().writeAndFlush(new AdminPacket(AdminOpcode.CHALLENGE, connection.openChallenge()));
            return;
        }

        String challenge = connection.takeChallenge();
        String key = payload.readStrictString(AdminLinkConstants.KEY_LENGTH);
        String signature = payload.readStrictString(IdentityConstants.SIGNATURE_LENGTH);

        // One wrong field closes the link, without saying which.
        if (opcode != AdminOpcode.PROOF || challenge == null || payload.size() != 0 || !CredentialController.isAdministrator(key)
                || !PlayerKeys.verify(key, AdminConstants.DOMAIN + challenge, signature)) throw new BufferUnderflowException();

        connection.setAdministrator();

        AdminPacket ready = new AdminPacket(AdminOpcode.READY, DirectoryController.getDirectory().getNetworkKey());

        ready.writeUnsignedByte(AdminConstants.READY_REMOVE_NAME | AdminConstants.READY_SOCIAL_ADDRESS);
        connection.getChannel().writeAndFlush(ready);
    }

    /**
     * Runs an API request. Only the API may read live details or initiate an action.
     * @param connection The API's connection.
     * @param payload The rest of the frame.
     * @param opcode What it asks for.
     */

    private void handleRequest(Connection connection, InputBuffer payload, AdminOpcode opcode) {
        Channel channel = connection.getChannel();

        switch (opcode) {
            case REMOVE_NAME -> read(connection, payload, NameRemoval.class, AdminLinkConstants.MAX_QUERY_BYTES,
                    request -> DirectoryController.removeName(channel, request));
            case WEB -> read(connection, payload, WebRequest.class, AdminLinkConstants.MAX_WEBSITE_QUERY_BYTES,
                    request -> DirectoryController.answerWebsite(channel, request));
            case SOCIAL -> read(connection, payload, SocialRequest.class, AdminLinkConstants.MAX_QUERY_BYTES,
                    request -> DirectoryController.administer(channel, request));
            case MENUS -> read(connection, payload, UiMenuRequest.class, AdminLinkConstants.MAX_QUERY_BYTES,
                    request -> AdminPacket.send(channel, AdminOpcode.RESPONSE, NetworkController.getMenus(request)));
            case COMMAND -> read(connection, payload, AdminCommand.class, AdminConstants.REPORT_BYTES,
                    command -> CommandController.execute(channel, command));
            case DIRECTORY -> {
                requireEnd(payload);
                AdminPacket.send(channel, AdminOpcode.RESPONSE, NetworkController.createDirectory());
            }
            case SNAPSHOT -> {
                long cursor = payload.readLong();

                requireEnd(payload);
                AdminPacket.send(channel, AdminOpcode.RESPONSE, NetworkController.createSnapshot(cursor));
            }
            default -> throw new BufferUnderflowException();
        }
    }

    /**
     * Takes what a registered server publishes, reports or acknowledges.
     * @param connection The server's connection, which names it. It never supplies its own id.
     * @param payload The rest of the frame.
     * @param opcode What it sends.
     */

    private void handleServer(Connection connection, InputBuffer payload, AdminOpcode opcode) {
        GameServer server = connection.getServer();

        // Only a reporting region negotiated this link.
        if (!server.hasCapability(AdminConstants.TELEMETRY_V1)) throw new BufferUnderflowException();

        switch (opcode) {
            case MENUS -> read(connection, payload, UiMenus.class, AdminConstants.MENU_BYTES, server::publishMenus);
            case REPORT -> read(connection, payload, ServerReport.class, AdminConstants.REPORT_BYTES, report -> {
                // A whole report costs far more than its frames.
                if (!connection.getReportLimit().take()) throw new BufferUnderflowException();

                TelemetryController.accept(server, report);
            });
            case GAME -> read(connection, payload, GameAction.class, AdminConstants.GAME_ACTION_BYTES,
                    action -> SubmissionController.submit(server, action));
            case ACK -> read(connection, payload, AdminReply.class, AdminLinkConstants.MAX_QUERY_BYTES,
                    reply -> CommandController.acknowledge(server, reply));
            default -> throw new BufferUnderflowException();
        }
    }

    /**
     * Joins a message's fragments and handles it once it is complete.
     * @param connection The connection, which keeps the fragments so far.
     * @param payload One fragment.
     * @param type The message's record.
     * @param limit The most inflated bytes.
     * @param handler Takes the whole message.
     * @param <T> The message's record.
     */

    private static <T> void read(Connection connection, InputBuffer payload, Class<T> type, int limit, Consumer<T> handler) {
        T message = connection.getAdminReader().read(payload, type, limit);

        // More fragments are on their way.
        if (message != null) handler.accept(message);
    }

    /**
     * @param payload The rest of a frame that must end here.
     */

    private static void requireEnd(InputBuffer payload) {
        if (payload.size() != 0) throw new BufferUnderflowException();
    }
}
