package com.openrac.server.controllers;

import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.hello.HelloDetails;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.net.packets.out.HelloPacket;
import com.openrac.common.net.packets.out.UiPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.RoomConstants;
import com.openrac.common.utils.auth.LoginProof;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.ServerKeys;
import com.openrac.common.utils.logger.Log;
import com.openrac.hub.directory.Names;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.game.session.Greeting;
import com.openrac.server.game.session.Session;
import com.openrac.server.game.session.SessionOffers;
import com.openrac.server.net.Connection;
import com.openrac.server.net.discovery.ServerListing;
import com.openrac.server.system.constants.IntegrityConstants;
import com.openrac.server.system.constants.SessionConstants;

/**
 * Opens a session for a connection that said hello, or tells it why it cannot have one. It keeps
 * no state and takes no lock: a connection greets once, on its own event loop.
 */

public class GreetingController {
    /**
     * Opens the session and answers with its id and what the server offers it.
     * @param connection The connection that said hello.
     * @param greeting What the client says of itself.
     * @param requiresIntegrity Whether clients of the current protocol must check their data.
     */

    public static void open(Connection connection, Greeting greeting, boolean requiresIntegrity) {
        // Whoever refused it has answered already.
        if (!isWelcome(connection, greeting) || !isPlayable(connection, greeting, requiresIntegrity)) return;

        Channel channel = connection.getChannel();
        ServerKey key = ServerKeys.forChannel(channel);
        int features = greeting.details().features();
        int keyFeature = LoginProof.feature(channel, key, features);
        Session session = create(channel, greeting, key != null, keyFeature != 0);

        connection.setSession(session);
        log(connection, session, greeting);
        SessionController.add(session);
        greet(session);

        Log.debug("Game offer session=" + session.getId() + " clientFlags=" + features + ".");
        session.send(SessionOffers.createGreeting(session, features, keyFeature));

        String message = RegionController.getPolicy().settings().motd();

        // Most servers have no message of the day.
        if (!message.isEmpty()) session.send(new UiPacket(Opcodes.Ui.NOTICE, message));

        // Without a login to wait for, the greeting is all there is.
        if (keyFeature == 0) MapController.welcome(session);
    }

    /**
     * Tells a client why it cannot play here, then closes its connection.
     * @param connection The connection.
     * @param error The reason.
     */

    private static void refuse(Connection connection, ErrorPacket error) {
        connection.getChannel().writeAndFlush(error).addListener(ChannelFutureListener.CLOSE);
    }

    /**
     * Creates the session of a client the server takes.
     * @param channel Its connection.
     * @param greeting What the client says of itself.
     * @param keyed Whether the server has a key, and so never shows a name nobody proved.
     * @param loginRequired Whether this client has to log in with a key of its own.
     * @return The session.
     */

    private static Session create(Channel channel, Greeting greeting, boolean keyed, boolean loginRequired) {
        HelloDetails details = greeting.details();
        String name = keyed ? Names.createGuestName(greeting.name()) : greeting.name();
        Session session = new Session(channel, name, greeting.hasFeature(CapabilityConstants.CLIENT_RESUMES), greeting.hasFeature(CapabilityConstants.CLIENT_SLOTS),
                greeting.hasFeature(CapabilityConstants.CLIENT_KEEPS_ALIVE));

        session.getClient().describe(details.protocol(), details.build(), details.region(), details.width());
        session.getClient().play(greeting.version());
        session.getClient().setExtensions(greeting.getExtensions(loginRequired));
        session.getMetrics().setVersion(greeting.version());
        session.getMetrics().setMods(greeting.declaresMods() ? "NONE" : "UNKNOWN");

        // Clients that opt in get their data checked.
        if (greeting.hasFeature(CapabilityConstants.CLIENT_INTEGRITY)) session.getClient().enableDataChecks();

        // Everything about chat and coming back starts from here.
        if (greeting.hasFeature(CapabilityConstants.CLIENT_CHAT)) {
            session.getClient().enableChat(loginRequired);

            // Only a secure link can prove who it was.
            if (SessionOffers.allowsReconnect(session)) session.getClient().allowReconnect();
        }

        return session;
    }

    /**
     * Logs who came in and with which client.
     * @param connection The connection.
     * @param session Its new session.
     * @param greeting What the client says of itself.
     */

    private static void log(Connection connection, Session session, Greeting greeting) {
        HelloDetails details = greeting.details();
        String build = details.build().isEmpty() ? "" : ", build " + details.build();

        Log.info("Session " + session.getId() + " (" + session.getName() + ", version " + greeting.version() + ", protocol " + details.protocol() + ", "
                + details.region() + ", width " + details.width() + build + ") connection=" + connection.getChannel().id().asShortText() + ".");
    }

    /**
     * Tells a client its session id, with the protocols the server takes for clients that show it.
     * @param session The session.
     */

    public static void greet(Session session) {
        HelloPacket reply = new HelloPacket(session.getId());

        // Older clients stop at the id.
        if (session.hasAdminProtocol()) {
            reply.writeUnsignedByte(RoomConstants.POLICY_VERSION);
            reply.writeShort((short) SessionConstants.MIN_CLIENT_PROTOCOL);
            reply.writeShort((short) SessionConstants.MAX_CLIENT_PROTOCOL);
        }

        session.send(reply);
        session.getAccess().publishVoiceMute();
    }

    /**
     * Checks whether the server takes the player's address and connection at all.
     * @param connection The connection that said hello.
     * @param greeting What the client says of itself.
     * @return Whether it may go on. When not, it was answered.
     */

    private static boolean isWelcome(Connection connection, Greeting greeting) {
        Channel channel = connection.getChannel();

        // Before login only the address can be banned or the region closed.
        if (SanctionController.refuseBanned(channel, greeting.hasExtension(CapabilityConstants.EXT_ADMIN), 0, "", "", "", false) || !RegionController.admit(channel)) return false;

        // The password is asked for by newer clients over a secure link.
        if (ServerListing.getPolicy().locked() && (!greeting.hasExtension(CapabilityConstants.EXT_FILTERS) || !AdmissionRules.isSecure(channel))) {
            connection.reject("tried to join a locked server");
            return false;
        }

        // Such fields only come from a broken client.
        if (!greeting.isValid()) {
            connection.reject("sent an invalid hello");
            return false;
        }

        return true;
    }

    /**
     * Checks whether the client's game fits the ones this server relays.
     * @param connection The connection that said hello.
     * @param greeting What the client says of itself.
     * @param requiresIntegrity Whether clients of the current protocol must check their data.
     * @return Whether it does. When not, the client was told why and is being closed.
     */

    private static boolean isPlayable(Connection connection, Greeting greeting, boolean requiresIntegrity) {
        int protocol = greeting.details().protocol();

        // A client is told which side has to update.
        if (protocol < SessionConstants.MIN_CLIENT_PROTOCOL || protocol > SessionConstants.MAX_CLIENT_PROTOCOL) {
            String side = protocol < SessionConstants.MIN_CLIENT_PROTOCOL ? "update" : "server-old";

            refuse(connection, new ErrorPacket(Opcodes.Error.INCOMPATIBLE,
                    side + " " + SessionConstants.MIN_CLIENT_PROTOCOL + " " + SessionConstants.MAX_CLIENT_PROTOCOL));
            return false;
        }

        // Older protocols never had the check.
        if (requiresIntegrity && protocol == SessionConstants.CURRENT_PROTOCOL && !greeting.hasFeature(CapabilityConstants.CLIENT_INTEGRITY)) {
            refuse(connection, new ErrorPacket(Opcodes.Error.GAME_DATA, IntegrityConstants.CHECK_REQUIRED));
            return false;
        }

        return true;
    }
}
