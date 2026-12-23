package com.openrac.server.controllers;

import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.EventLoopGroup;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslHandler;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.admin.AdminOpcode;
import com.openrac.common.net.packets.model.moderation.GameAction;
import com.openrac.common.net.packets.out.AdminPacket;
import com.openrac.common.net.packets.out.HubPacket;
import com.openrac.common.system.constants.AdminConstants;
import com.openrac.common.system.constants.TlsConstants;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.net.hub.HubConnector;
import com.openrac.server.net.packets.hub.out.RegistrationPacket;
import com.openrac.server.net.packets.hub.out.StatusPacket;
import com.openrac.server.system.Mode;
import com.openrac.server.system.constants.Constants;
import com.openrac.server.system.constants.HubConstants;
import com.openrac.server.system.constants.RegionConstants;

import java.util.concurrent.TimeUnit;

/**
 * This server's link to the hub that lists it. It registers on connecting, sends its player and
 * party counts as a heartbeat every few seconds, and connects again whenever the hub goes away.
 */

public final class HubController {
    private static HubConnector connector; // Null until the server starts.
    private static String localCredential = ""; // Set in "all" mode, whose hub needs no key.

    private static volatile Channel channel; // Null while there is no link.
    private static volatile int extensions; // The optional parts the hub agreed to.
    private static volatile boolean refused; // The hub refused this server's key, so it stops trying.

    private HubController() {}

    /**
     * Starts connecting, and reports on a schedule from then on.
     * @param loops The event loops the link runs on.
     * @param address The hub's host:port.
     * @param client The authenticated TLS configuration for this hub.
     */

    public static void start(EventLoopGroup loops, String address, SslContext client) {
        connector = new HubConnector(loops, address, client);
        connector.connect();

        loops.scheduleAtFixedRate(HubController::report, HubConstants.REGION_REPORT_SECONDS, HubConstants.REGION_REPORT_SECONDS, TimeUnit.SECONDS);
    }

    /**
     * Tells the hub this server is closing, so players stop being sent to it.
     */

    public static void stop() {
        Channel link = getLink();

        // Without a link there is nobody to tell.
        if (link == null) return;

        link.writeAndFlush(new HubPacket(Opcodes.Hub.CLOSING))
                .addListener(ChannelFutureListener.CLOSE)
                .awaitUninterruptibly(HubConstants.CLOSING_SECONDS, TimeUnit.SECONDS);
    }

    /**
     * Takes a connected link to the hub and registers on it.
     * @param link The connected channel.
     */

    public static void attach(Channel link) {
        extensions = 0;
        channel = link;

        // An unnamed server logs under the process's name.
        String title = RegionConstants.SERVER_NAME.isEmpty() ? Constants.NAME : RegionConstants.SERVER_NAME;

        Log.notice("Registering " + title + " in region " + RegionConstants.REGION + " with the hub connection=" + link.id().asShortText() + ".");

        link.writeAndFlush(createRegistration());
    }

    /**
     * Forgets a link that closed.
     * @param link The closed channel.
     */

    public static void detach(Channel link) {
        // An old link closing late must not clear the current one.
        if (link != channel) return;

        channel = null;
        extensions = 0;
        TokenController.failAll();
    }

    /**
     * Notes which optional parts of the link the hub agreed to, and sends what they ask for at once.
     * @param link The registered channel.
     * @param accepted The parts, one bit each.
     */

    public static void negotiate(Channel link, int accepted) {
        // A previous connection cannot publish menus on its replacement.
        if (link != channel) return;

        extensions = accepted;

        // The browser should not wait for the next heartbeat.
        if (hasExtension(AdminConstants.SERVER_DETAILS)) link.writeAndFlush(createStatus());
        // The menu set is static for the lifetime of this process.
        if (hasExtension(AdminConstants.UI_DESCRIPTIONS)) AdminPacket.send(link, AdminOpcode.MENUS, UiController.getMenus());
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
     * Sends a player's action to the hub, which decides and records it.
     * @param action The action.
     */

    public static void submit(GameAction action) {
        Channel link = getLink();

        // It is sent again with the next heartbeat.
        if (link != null && canModerate() && link.isWritable()) AdminPacket.send(link, AdminOpcode.GAME, action);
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
            connector.connect();
            return;
        }

        link.writeAndFlush(createStatus());

        // Actions sent while the hub was away still wait.
        if (canModerate()) HubActionController.retry();
        // A hub that falls behind gets the next interval's report.
        if (hasExtension(AdminConstants.TELEMETRY_V1) && link.isWritable()) AdminPacket.send(link, AdminOpcode.REPORT, TelemetryController.createReport());
    }

    /**
     * @return The registration this server opens its link with.
     */

    public static RegistrationPacket createRegistration() {
        return new RegistrationPacket(Constants.MODE == Mode.ALL ? localCredential : HubConstants.OFFICIAL_SERVER_KEY);
    }

    /**
     * @return The heartbeat: this server's player and party counts.
     */

    public static StatusPacket createStatus() {
        return new StatusPacket(hasExtension(AdminConstants.SERVER_DETAILS));
    }

    /**
     * Tells whether decisions here need the hub's own record, even while the hub is away.
     * @return Whether this is an official server or runs its own hub.
     */

    public static boolean requiresAudit() {
        return Constants.MODE == Mode.ALL || RegionController.isManaged() && !HubConstants.OFFICIAL_SERVER_KEY.isEmpty();
    }

    /**
     * @return Whether the hub can take players' actions right now.
     */

    public static boolean canModerate() {
        Channel link = getLink();

        return link != null && hasExtension(AdminConstants.GAME_ACTIONS) && isManaging(link);
    }

    /**
     * Tells whether a link may give this server orders.
     * @param link The channel an order came on.
     * @return Whether it is the current one, authenticated, and both sides agreed to it.
     */

    public static boolean isManaging(Channel link) {
        SslHandler tls = link.pipeline().get(SslHandler.class);
        boolean authenticated = tls != null && tls.handshakeFuture().isSuccess();

        return link == getLink() && authenticated && RegionController.isManaged() && hasExtension(AdminConstants.ACTIONS);
    }

    /**
     * @param extension An optional part of the link, as its bit.
     * @return Whether the hub agreed to it.
     */

    public static boolean hasExtension(int extension) {
        return (extensions & extension) != 0;
    }

    /**
     * @return The link to the hub while it is open, else null.
     */

    public static Channel getLink() {
        Channel link = channel;

        // A closed link counts as none.
        return link != null && link.isActive() ? link : null;
    }

    /**
     * @param mode What this process runs.
     * @return The hub to register with: this process's own, or HUB_ADDRESS.
     */

    public static String getAddress(Mode mode) {
        // A single process runs its hub beside it, on this machine.
        return mode == Mode.ALL ? HubConstants.LOCAL_HUB_ADDRESS : HubConstants.HUB_ADDRESS;
    }

    /**
     * @param credential What the hub in this process knows its own region by.
     */

    public static void setLocalCredential(String credential) {
        localCredential = credential;
    }
}
