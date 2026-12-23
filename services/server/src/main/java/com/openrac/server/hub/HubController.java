package com.openrac.server.hub;

import com.openrac.server.moderation.AdminService;
import com.openrac.server.ui.UiController;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslHandler;
import io.netty.util.AttributeKey;

import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.ServerDetails;
import com.openrac.hub.accounts.identity.NameSnapshot;
import com.openrac.server.discovery.Status;
import com.openrac.net.packets.out.AdminPacket;
import com.openrac.system.Environment;
import com.openrac.net.netty.PacketChannelInitializer;
import com.openrac.net.netty.handlers.PacketHandler;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.IncomingPacket;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.net.packets.out.AccountPacket;
import com.openrac.net.packets.out.ErrorPacket;
import com.openrac.net.packets.out.HubPacket;
import com.openrac.net.packets.out.RegisterPacket;
import com.openrac.net.tls.ServerTls;
import com.openrac.server.Constants;
import com.openrac.server.Session;
import com.openrac.server.SessionRegistry;
import com.openrac.server.net.packets.PacketRouter;
import com.openrac.server.party.PartyController;
import com.openrac.utils.logger.Log;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * This server's link to the hub that lists it. It registers on connecting, sends its player and
 * party counts as a heartbeat every few seconds, asks the hub whose session a player's token is,
 * and connects again whenever the hub goes away.
 */

public class HubController {
    // Players waiting on the hub's answer to their token, by request.
    private static final Map<Integer, Session> pending = new ConcurrentHashMap<>();
    private static final AtomicInteger nextRequest = new AtomicInteger(1);

    private static final AttributeKey<Admin.Scores> scores = AttributeKey.valueOf(HubController.class, "scores");
    private static volatile int extensions;
    private static String localCredential = "";
    private static EventLoopGroup group;
    private static SslContext tls;
    private static String host;
    private static int port;

    private static volatile Channel channel; // Null while there is no link.
    private static volatile boolean refused; // The hub refused this server's key, so it stops trying.
    private static volatile boolean warned; // Whether this outage was logged already.
    private static volatile boolean connecting; // An attempt is under way, so reports wait for it.

    /**
     * Starts connecting, and reports on a schedule from then on.
     * @param loops The event loops the link runs on.
     * @param address The hub's host:port.
     * @param client The authenticated TLS configuration for this hub.
     */

    public static void start(EventLoopGroup loops, String address, SslContext client) {
        int colon = address.lastIndexOf(':');

        group = loops;
        tls = client;

        // IPv6 addresses come in brackets.
        host = address.substring(0, colon).replace("[", "").replace("]", "");
        port = Integer.parseInt(address.substring(colon + 1));

        connect();

        group.scheduleAtFixedRate(HubController::report, Constants.REGION_REPORT_SECONDS, Constants.REGION_REPORT_SECONDS, TimeUnit.SECONDS);
    }

    /**
     * Tells the hub this server is closing, so players stop being sent to it.
     */

    public static void stop() {
        Channel link = getLink();

        // Without a link there is nobody to tell.
        if (link == null) return;

        link.writeAndFlush(new HubPacket(Opcodes.Hub.CLOSING)).addListener(ChannelFutureListener.CLOSE).awaitUninterruptibly(2, TimeUnit.SECONDS);
    }

    /**
     * Takes a connected link to the hub and registers on it.
     * @param link The connected channel, its pipeline built by {@link #getInitializer()}.
     */

    public static void attach(Channel link) {
        extensions = 0;
        channel = link;
        warned = false;

        // An unnamed server logs under the process's name.
        String title = Constants.SERVER_NAME.isEmpty() ? Constants.NAME : Constants.SERVER_NAME;

        Log.notice("Registering " + title + " in region " + Constants.REGION + " with the hub connection=" + link.id().asShortText() + ".");

        link.writeAndFlush(getRegistration());
    }

    /**
     * Asks the hub whose session a player's token is. The player is told once the hub answers.
     * @param session The player that gave the token.
     * @param token The token from its hub login.
     */

    public static void verify(Session session, String token) {
        Channel link = getLink();

        // Without the hub nobody can vouch for the token.
        if (link == null) {
            session.send(new ErrorPacket(Opcodes.Error.TRY_LATER));
            return;
        }

        int request = nextRequest.getAndIncrement();

        pending.put(request, session);
        link.writeAndFlush(new HubPacket(request, token));
    }

    /**
     * Connects to the hub, and registers once connected.
     */

    private static void connect() {
        // Reports that pile up behind a stall would each open a link.
        if (connecting) return;

        connecting = true;

        new Bootstrap()
                .group(group)
                .channel(NioSocketChannel.class)
                .option(ChannelOption.TCP_NODELAY, true)
                .handler(new ChannelInitializer<Channel>() {
                    /**
                     * @param link The outbound connection, before TCP connects.
                     */

                    @Override
                    protected void initChannel(Channel link) {
                        SslHandler handler = tls.newHandler(link.alloc(), host, port);

                        handler.setHandshakeTimeout(ServerTls.HANDSHAKE_SECONDS, TimeUnit.SECONDS);
                        link.pipeline().addLast(handler, getInitializer());
                    }
                })
                .connect(host, port)
                .addListener((ChannelFutureListener) future -> {
                    // The hub is not up: the next report tries again.
                    if (!future.isSuccess()) {
                        // One line per outage, not one per attempt.
                        if (!warned) Log.warning("Could not reach the hub at " + host + ":" + port + ", retrying.");

                        warned = true;
                        connecting = false;
                        return;
                    }

                    Channel link = future.channel();

                    link.pipeline().get(SslHandler.class).handshakeFuture().addListener(result -> {
                        // Registration carries a secret and must wait for authentication.
                        if (result.isSuccess()) attach(link);
                        else {
                            Log.warning("TLS to hub " + host + ":" + port + " failed: " + result.cause().getMessage() + ".");
                            link.close();
                        }

                        connecting = false;
                    });
                });
    }

    /**
     * Sends the heartbeat, or connects again.
     */

    private static void report() {
        // A wrong key stays wrong until the operator fixes it.
        if (refused) return;

        Channel link = getLink();

        // No link: try to make one, which registers on success.
        if (link == null) {
            channel = null;
            connect();
            return;
        }

        link.writeAndFlush(getStatus());
        if (moderates()) AdminService.retry();
        if ((extensions & Admin.TELEMETRY_V1) != 0 && link.isWritable()) AdminPacket.send(link, Admin.Op.REPORT, Telemetry.report());
    }

    /**
     * Tells the player the hub's answer to its token.
     * @param request The request the hub answers.
     * @param accountId The account the token belongs to, 0 when it is no session.
     * @param name The account's name.
     */

    public static void complete(int request, long accountId, String name) {
        Session session = pending.remove(request);

        // The player left while the hub answered.
        if (session == null) return;

        // Account id 0 means the token is no session.
        if (accountId == 0) {
            session.send(new ErrorPacket(Opcodes.Error.SESSION_INVALID));
            return;
        }

        // A delayed legacy token cannot replace an authenticated key.
        if (!session.getPlayerKey().isEmpty() || session.getAccountId() != 0 || session.getParty() != null) return;

        if (RegionAdmin.policy().limits(accountId, "", session.getInstallId(), session.getChannel().remoteAddress()).banned()) {
            session.close();
            return;
        }
        session.identify(name, "", session.getInstallId(), accountId);
        session.send(new AccountPacket(accountId, name, "", false));

        Log.info("Session " + session.getId() + " is account " + accountId + " (" + name + ").");
    }

    /**
     * Acts on a refusal from the hub.
     * @param reason Why the hub refused.
     */

    public static void refuse(Opcodes.Error reason) {
        // A wrong key is final, but a full hub may free up.
        if (reason == Opcodes.Error.REGION_KEY) {
            refused = true;
            Log.error("The hub refused REGION_KEY; this server will not be listed.");
            return;
        }

        Log.warning("The hub refused this server: " + reason + ".");
    }

    /**
     * Answers every waiting player once the link is gone.
     */

    private static void handleClosed() {
        channel = null;

        for (Session session : pending.values()) session.send(new ErrorPacket(Opcodes.Error.TRY_LATER));

        pending.clear();
    }

    /**
     * @param link Authenticated channel carrying the original registration.
     * @param snapshot Scores calculated for that registration alone.
     */

    public static void receiveScores(Channel link, Admin.Scores snapshot) {
        // A late reply cannot survive reconnecting on a different channel.
        if (accepts(link) && (extensions & Admin.TRUST_SCORES) != 0) link.attr(scores).set(snapshot);
    }

    /**
     * @param account Account verified by the hub or player key login.
     * @return Whether the current registration can vouch for this account.
     */

    public static boolean trusted(long account) {
        Channel link = getLink();
        // Missing hub state keeps private rooms closed.
        if (link == null || !accepts(link)) return false;

        Admin.Scores snapshot = link.attr(scores).get();
        return snapshot != null && snapshot.permits(account, Constants.TRUSTED_MIN_SCORE, System.currentTimeMillis());
    }

    /** Unknown or stale remote scores leave matchmaking to local reviews. */
    public static boolean lowTrust(long account) {
        Channel link = getLink();
        if (link == null || !accepts(link)) return false;
        Admin.Scores snapshot = link.attr(scores).get();
        long now = System.currentTimeMillis();
        return snapshot != null && snapshot.expires() > now && snapshot.expires() <= now + Admin.SCORE_LIFETIME_MS
                && snapshot.values().getOrDefault(account, 50) < 50;
    }

    /** A managed server must still require an audit acknowledgement during a hub outage. */
    public static boolean requiresAudit() {
        return Constants.MODE == Mode.ALL || RegionAdmin.enabled() && !Environment.getString("OFFICIAL_SERVER_KEY", "").isEmpty();
    }

    /** @return Whether the active hub can authorize in-game operations. */

    public static boolean moderates() {
        Channel link = getLink();
        return link != null && (extensions & Admin.GAME_ACTIONS) != 0 && accepts(link);
    }

    /**
     * Submits an operation over the current authenticated link.
     * @param action Region decision awaiting audit.
     */

    public static void submit(Admin.GameAction action) {
        Channel link = getLink();
        if (link != null && moderates() && link.isWritable()) AdminPacket.send(link, Admin.Op.GAME, action);
    }

    /** @return The link to the hub while it is open, else null. */
    private static Channel getLink() {
        Channel link = channel;

        // A closed link counts as none.
        return link != null && link.isActive() ? link : null;
    }

    /**
     * @param credential In-process region credential for MODE=all.
     */

    public static void setLocalCredential(String credential) {
        localCredential = credential;
    }

    /**
     * @param link Registration connection.
     * @param bits Accepted server extensions.
     */

    public static void negotiate(Channel link, int bits) {
        // A previous connection cannot publish menus on its replacement.
        if (link != channel) return;

        extensions = bits;
        if ((bits & ServerDetails.CAPABILITY) != 0) link.writeAndFlush(getStatus());
        // The menu set is static for the lifetime of this process.
        if ((bits & Admin.UI_DESCRIPTIONS) != 0) AdminPacket.send(link, Admin.Op.MENUS, UiController.menus());
    }

    /**
     * @param link Channel that delivered an operation.
     * @return Whether the active authenticated hub negotiated administrative actions.
     */

    public static boolean accepts(Channel link) {
        SslHandler tls = link.pipeline().get(SslHandler.class);
        return link == getLink() && tls != null && tls.handshakeFuture().isSuccess() && RegionAdmin.enabled() && (extensions & Admin.ACTIONS) != 0;
    }

    /**
     * @param mode What this process runs.
     * @return The hub to register with: this process's own, or HUB_ADDRESS.
     */

    public static String getAddress(Mode mode) {
        // A single process runs its hub beside it, on this machine.
        return mode == Mode.ALL ? "127.0.0.1:" + com.openrac.hub.Constants.PORT : Constants.HUB_ADDRESS;
    }

    /**
     * @return The pipeline a link to the hub runs: the shared codecs, then the link's handler.
     */

    public static PacketChannelInitializer getInitializer() {
        return new PacketChannelInitializer() {
            /**
             * Ends the pipeline with the hub link's handler.
             * @param pipeline The channel pipeline being built.
             */

            @Override
            protected void addLastHandlers(ChannelPipeline pipeline) {
                pipeline.addLast("hubHandler", new Handler());
            }
        };
    }

    /**
     * @return The registration this server opens its link with.
     */

    public static OutgoingPacket getRegistration() {
        RegisterPacket registration = new RegisterPacket(Constants.REGION_KEY, Constants.REGION.name(), Constants.REGION_HOST, Constants.PORT,
                SessionRegistry.getCount(), Constants.SERVER_NAME);
        int bits = Admin.TELEMETRY_V1 | Admin.UI_DESCRIPTIONS | ServerDetails.CAPABILITY | NameSnapshot.CAPABILITY;
        // Only opted-in regions can receive the hub's private projections.
        if (RegionAdmin.enabled()) {
            bits |= Admin.ACTIONS | Admin.GAME_ACTIONS;
            bits |= Admin.TRUST_SCORES;
        }
        registration.writeInt(bits);
        registration.writeString(Constants.VERSION);
        registration.writeString(Constants.MODE == Mode.ALL ? localCredential : Environment.getString("OFFICIAL_SERVER_KEY", ""));
        return registration;
    }

    /**
     * @return The heartbeat: this server's player and party counts.
     */

    public static OutgoingPacket getStatus() {
        HubPacket packet = new HubPacket(SessionRegistry.getCount(), PartyController.getCount());
        if ((extensions & ServerDetails.CAPABILITY) != 0) Status.details().write(packet);
        return packet;
    }

    /**
     * Reads what the hub sends a server.
     */

    private static class Handler extends PacketHandler {
        /**
         * Forgets the link when it closes.
         * @param ctx The channel handler context.
         */

        @Override
        public void channelInactive(ChannelHandlerContext ctx) {
            // An old link closing late must not clear the current one.
            if (ctx.channel() == channel) handleClosed();

            ctx.fireChannelInactive();
        }

        /**
         * Routes the hub's answers.
         * @param ctx The channel handler context.
         * @param packet The packet id.
         * @param payload The rest of the packet.
         */

        @Override
        protected void route(ChannelHandlerContext ctx, Packets packet, InputBuffer payload) {
            IncomingPacket<ChannelHandlerContext> incoming = PacketRouter.getHub(packet);

            // Nothing else is meant for a server.
            if (incoming != null) incoming.handle(ctx, payload);
        }
    }
}
