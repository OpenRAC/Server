package com.openrac.server.discovery;

import io.netty.channel.ChannelFutureListener;
import io.netty.handler.ssl.SslHandler;

import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.net.packets.model.Roles;
import com.openrac.net.packets.model.ServerDetails;
import com.openrac.server.moderation.AdminService;
import com.openrac.server.party.PartyController;
import com.openrac.server.results.ResultOutbox;
import com.openrac.server.Constants;
import com.openrac.server.Session;
import com.openrac.server.SessionRegistry;
import com.openrac.server.hub.Mode;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.system.Environment;
import com.openrac.utils.logger.Log;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

/**
 * A single launcher query over authenticated TLS. Discovery never opens a player session,
 * consumes a player's login challenge or gives an unauthenticated datagram a reply.
 */

public final class Status extends IncomingPacket {
    private static final int VERSION = 1;
    private static final String description = description(Environment.getString("SERVER_DESCRIPTION", "").strip());
    private static final int modes = Math.clamp(Environment.getInt("SERVER_MODES", 7), 1, 7);
    public static final int CAPACITY = 32 * 64;

    private static String description(String text) {
        if (text.getBytes(StandardCharsets.UTF_8).length > 192 || text.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("SERVER_DESCRIPTION must fit 192 printable UTF-8 bytes");
        return text;
    }

    /** @return The current server capabilities and number of connected moderators. */
    public static ServerDetails details() {
        int flags = ServerDetails.VOICE;
        if (serverSettings.locked()) flags |= ServerDetails.LOCKED;
        if (ResultOutbox.current() != null) flags |= ServerDetails.RANKED;
        int admins = 0;
        for (Session session : SessionRegistry.members())
            if (!session.isAway() && session.getChannel().isActive() && AdminService.role(session).rank() >= Roles.MODERATOR.rank()) admins++;
        return new ServerDetails(description, CAPACITY, modes, flags, admins);
    }

    static OutgoingPacket browser(int players) {
        OutgoingPacket reply = new OutgoingPacket(Packets.STATUS.ordinal(), ServerDetails.VERSION);
        reply.writeString(Constants.SERVER_NAME);
        reply.writeString(Constants.REGION.name());
        reply.writeInt(players);
        reply.writeInt(PartyController.getCount());
        details().write(reply);
        return reply;
    }

    private static final Settings serverSettings = new Settings(Constants.MODE == Mode.PRIVATE, Environment.getBoolean("SERVER_LOCKED", false) || !Environment.getString("SERVER_PASSWORD", "").isEmpty(),
            Environment.getString("SERVER_RULES", "Respect other players. No cheating or harassment."),
            Environment.getString("SERVER_PRIVACY",
                    "The operator sees your IP address, public player identity and game traffic. Ask the operator about retention and deletion."),
            recommendations(Environment.getString("SERVER_RECOMMENDS", "")));

    /**
     * A status request replaces HELLO and ends the connection.
     */

    public Status() {
        super(false);
    }

    /**
     * @param connection A connection which has completed TLS but sent no HELLO.
     * @param payload The exact supported schema byte.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        int version = payload.size() == 1 ? payload.readUnsignedByte() : 0;
        SslHandler tls = connection.getChannel().pipeline().get(SslHandler.class);
        // Only authenticated TLS clients sending one version byte get a reply.
        if (connection.getSession() != null || tls == null || !tls.handshakeFuture().isSuccess()
                || version != VERSION && version != ServerDetails.VERSION) {
            connection.reject("sent invalid STATUS");
            return;
        }

        int players = SessionRegistry.getCount();
        Log.info("Discovery status players=" + players + " hidden=" + serverSettings.hidden() + " locked=" + serverSettings.locked());
        OutgoingPacket reply = version == VERSION ? serverSettings.snapshot(players) : browser(players);
        connection.getContext().writeAndFlush(reply).addListener(ChannelFutureListener.CLOSE);
    }

    /**
     * @param text Comma-separated endpoints. No lookups take place here.
     * @return At most eight distinct recommendations.
     */

    static List<String> recommendations(String text) {
        // An unset list advertises nothing.
        if (text.isBlank()) return List.of();

        List<String> entries = Arrays.stream(text.split(",", -1)).map(String::strip).distinct().toList();
        // Browsers only have room for a short list.
        if (entries.size() > 8) throw new IllegalArgumentException("At most eight SERVER_RECOMMENDS addresses");

        for (String entry : entries) {
            URI uri = URI.create("tcp://" + entry);
            // Each entry must be a bare host and port.
            if (entry.length() > 259 || uri.getHost() == null || uri.getPort() < 1 || uri.getPort() > 65535
                    || !entry.equals(uri.getHost() + ":" + uri.getPort())) throw new IllegalArgumentException("Invalid SERVER_RECOMMENDS address");
        }
        return entries;
    }

    /**
     * Reads the operator policy shared by discovery and login.
     * @return The same operator policy used at discovery and login.
     */

    public static Settings settings() {
        return serverSettings;
    }

    /**
     * Immutable metadata advertised to browsers. A hidden server can still be typed directly.
     */

    public record Settings(boolean hidden, boolean locked, String rules, String privacy, List<String> recommendations) {
        /**
         * Validate byte counts before writing any packet.
         */

        public Settings {
            // The status page shows both texts as plain bounded lines.
            for (String text : List.of(rules, privacy))
                if (text.isBlank() || text.getBytes(StandardCharsets.UTF_8).length > 1024 || text.chars().anyMatch(Character::isISOControl))
                    throw new IllegalArgumentException("Rules and privacy must each contain 1 to 1024 printable UTF-8 bytes");
            // A hidden server does not recommend others.
            recommendations = hidden ? List.of() : List.copyOf(recommendations);
        }

        /**
         * @param players Connected game sessions at the time of the query.
         * @return A bounded snapshot without player identities or resolved client addresses.
         */

        OutgoingPacket snapshot(int players) {
            OutgoingPacket reply = new OutgoingPacket(Packets.STATUS.ordinal(), VERSION);
            // Bit 0 flags hidden and bit 1 flags locked.
            reply.writeUnsignedByte((hidden ? 1 : 0) | (locked ? 2 : 0));
            reply.writeInt(players);
            reply.writeString(Constants.SERVER_NAME);
            reply.writeString(Constants.REGION.name());
            reply.writeString(rules);
            reply.writeString(privacy);
            reply.writeUnsignedByte(recommendations.size());
            recommendations.forEach(reply::writeString);
            return reply;
        }

        /**
         * @return The commitment clients check before proving a player identity.
         */

        public String policy() {
            try {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                return HexFormat.of().formatHex(digest.digest((rules + "\0" + privacy).getBytes(StandardCharsets.UTF_8)));
            } catch (NoSuchAlgorithmException missing) {
                throw new IllegalStateException(missing);
            }
        }
    }
}
