package com.openrac.server.net.packets.game.in;

import io.netty.channel.ChannelFutureListener;

import com.openrac.net.packets.out.UiPacket;
import com.openrac.net.packets.model.Admin;
import com.openrac.server.hub.RegionAdmin;
import com.openrac.server.hub.Telemetry;
import com.openrac.hub.accounts.identity.Names;
import com.openrac.identity.Login;
import com.openrac.identity.ServerKey;
import com.openrac.identity.ServerKeys;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.DiscRegion;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.model.AdmissionPolicy;
import com.openrac.net.packets.model.HelloDetails;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.out.ErrorPacket;
import com.openrac.net.packets.out.UdpPacket;
import com.openrac.server.Constants;
import com.openrac.server.Session;
import com.openrac.server.SessionRegistry;
import com.openrac.server.discovery.Status;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.utils.Utils;
import com.openrac.utils.logger.Log;

/**
 * Creates the session from the client's version and display name, and from what the client says it
 * plays: its relay protocol, build, disc and widest room, which newer clients add at the end.
 */

public class IncomingHelloPacket extends IncomingPacket {
    private final boolean required;

    IncomingHelloPacket(boolean required) {
        super(false);
        this.required = required;
    }

    /**
     * Creates the packet; the greeting is the one packet that needs no session.
     */

    public IncomingHelloPacket() {
        this(Constants.REQUIRE_INTEGRITY);
    }

    /**
     * Opens the session and answers with its id and the UDP offer.
     * @param connection The connection that said hello.
     * @param payload The hello packet's payload.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        // One greeting per connection.
        if (connection.getSession() != null) {
            connection.reject("sent a second hello");
            return;
        }

        String version = payload.readString();
        String name = payload.readStrictString(128).strip();
        HelloDetails details = HelloDetails.read(payload);

        boolean declared = payload.size() > 0;
        if (!AdmissionPolicy.admit(connection.getChannel(), payload, details.features())) {
            Telemetry.event(Admin.Kind.MOD_REFUSAL, null, null, "MODS", 0);
            return;
        }
        int features = details.features();

        // Only clients that set the flag send an extension word.
        int extensions = (features & NetworkConstants.CLIENT_EXTENDED) != 0 ? payload.readInt() : 0;
        boolean filters = (extensions & NetworkConstants.EXT_FILTERS) != 0 && (features & NetworkConstants.CLIENT_CHAT) != 0;
        if (!com.openrac.server.party.AdmissionPolicy.secureChannel(connection.getChannel())) extensions &= ~NetworkConstants.EXT_ADMIN;
        boolean modern = filters && (extensions & NetworkConstants.EXT_ADMIN) != 0;
        if (com.openrac.server.moderation.Sanctions.refused(connection.getChannel(), modern, 0, "", "", "", false)
                || !RegionAdmin.admit(connection.getChannel())) return;
        if (Status.settings().locked() && (!filters || !com.openrac.server.party.AdmissionPolicy.secureChannel(connection.getChannel()))) {
            connection.reject("tried to join a locked server");
            return;
        }
        if (!filters) extensions &= ~(NetworkConstants.EXT_FILTERS | NetworkConstants.EXT_ADMIN);
        // The notice acknowledgement lives in the optional final offer byte.
        boolean notices = (extensions & NetworkConstants.EXT_NOTICES) != 0 && (features & NetworkConstants.CLIENT_CHAT) != 0;
        if (!notices) extensions &= ~NetworkConstants.EXT_NOTICES;
        if (!filters) extensions &= ~(NetworkConstants.EXT_ROOMS | NetworkConstants.EXT_INVITES);
        if ((extensions & NetworkConstants.EXT_ROOMS) == 0) extensions &= ~NetworkConstants.EXT_INVITES;
        int protocol = details.protocol();
        String build = details.build();
        DiscRegion region = details.region();
        int width = details.width();

        // Blank, oversized or control-laden fields only come from a broken client.
        if (!Utils.isValid(version, Constants.MAX_VERSION_LENGTH) || !Utils.isValid(name, Constants.MAX_NAME_LENGTH) || !com.openrac.hub.accounts.AccountController.isValidName(name)
                || build.length() > Constants.MAX_BUILD_LENGTH || hasControl(build)) {
            connection.reject("sent an invalid hello");
            return;
        }

        // A protocol this server no longer relays is told so, then closed.
        if (protocol < Constants.MIN_CLIENT_PROTOCOL || protocol > Constants.MAX_CLIENT_PROTOCOL) {
            String why = protocol < Constants.MIN_CLIENT_PROTOCOL ? "update" : "server-old";
            String range = Constants.MIN_CLIENT_PROTOCOL + " " + Constants.MAX_CLIENT_PROTOCOL;
            connection.getChannel().writeAndFlush(new ErrorPacket(Opcodes.Error.INCOMPATIBLE, why + " " + range))
                    .addListener(ChannelFutureListener.CLOSE);
            return;
        }

        if (required && protocol == Constants.CURRENT_PROTOCOL && (features & NetworkConstants.CLIENT_INTEGRITY) == 0) {
            connection.getChannel().writeAndFlush(new ErrorPacket(Opcodes.Error.GAME_DATA, Constants.CHECK_REQUIRED))
                    .addListener(ChannelFutureListener.CLOSE);
            return;
        }

        ServerKey key = ServerKeys.forChannel(connection.getChannel());
        int keyFeature = Login.feature(connection.getChannel(), key, features);

        // Key servers never display an unauthenticated HELLO as a claimed name.
        if (key != null) name = Names.guest(name);

        Session session = new Session(connection.getChannel(), name, (features & NetworkConstants.CLIENT_RESUMES) != 0,
                (features & NetworkConstants.CLIENT_SLOTS) != 0, (features & NetworkConstants.CLIENT_KEEPS_ALIVE) != 0);

        session.setClient(protocol, build, region, width);
        session.metrics.version = version;
        session.metrics.mods = declared ? "NONE" : "UNKNOWN";

        // Clients that opt in get their data checked.
        if ((features & NetworkConstants.CLIENT_INTEGRITY) != 0) session.enableDataChecks();

        // Servers without key login also support public rooms, observations and probes.
        session.setExtensions(keyFeature != 0 ? extensions : extensions & (NetworkConstants.EXT_PING
                | NetworkConstants.EXT_ROOMS | NetworkConstants.EXT_INVITES | NetworkConstants.EXT_FILTERS
                | NetworkConstants.EXT_ADMIN | NetworkConstants.EXT_MODERATOR | NetworkConstants.EXT_FAIRPLAY | NetworkConstants.EXT_NOTICES
                | NetworkConstants.EXT_SCORE_PING | NetworkConstants.EXT_VOICE_MUTE | NetworkConstants.EXT_QUICK_MATCH));
        connection.setSession(session);

        Log.info("Session " + session.getId() + " (" + name + ", version " + version + ", protocol " + protocol + ", " + region + ", width " + width
                + (build.isEmpty() ? "" : ", build " + build) + ") connection=" + connection.getChannel().id().asShortText() + ".");

        SessionRegistry.add(session);

        session.greet();

        // Shipped clients read hello as it was, so UDP comes separately.
        UdpPacket offer = new UdpPacket(session.getToken(), Constants.PORT, Constants.FEATURES | keyFeature, session.getResumeToken());

        // Clients consume the final chat byte before checking the discovery policy.
        if ((features & NetworkConstants.CLIENT_POLICY) != 0) offer.writeString(Status.settings().policy());

        // Chat is offered only to clients that asked for it.
        if ((features & NetworkConstants.CLIENT_CHAT) != 0) {
            session.enableChat(keyFeature != 0);
            if ((session.social.offer(session) & NetworkConstants.OFFER_RECONNECT) != 0) session.allowReconnect();
            offer.writeUnsignedByte(NetworkConstants.OFFER_CHAT | (filters ? NetworkConstants.OFFER_FILTERS : 0)
                    | session.social.offer(session) | session.quickOffer()
                    | (notices ? NetworkConstants.OFFER_NOTICES : 0)
                    | (Status.settings().locked() ? NetworkConstants.OFFER_LOCKED : 0));
        }
        Log.debug("Game offer session=" + session.getId() + " clientFlags=" + features + ".");
        session.send(offer);
        String motd = RegionAdmin.policy().settings().motd();
        if (!motd.isEmpty()) session.send(new UiPacket(Opcodes.Ui.NOTICE, motd));
    }

    /**
     * @param text A string read from the wire.
     * @return Whether it holds a control character, which no name or build has.
     */

    private static boolean hasControl(String text) {
        return text.chars().anyMatch(Character::isISOControl);
    }
}
