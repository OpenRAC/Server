package com.openrac.hub.controllers;

import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;

import com.openrac.common.moderation.Eligibility;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.admin.AdminAction;
import com.openrac.common.net.packets.model.admin.AdminCommand;
import com.openrac.common.net.packets.model.admin.AdminOpcode;
import com.openrac.common.net.packets.model.policy.ServerPolicy;
import com.openrac.common.net.packets.model.policy.ServerSettings;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;
import com.openrac.common.net.packets.out.AdminPacket;
import com.openrac.common.net.packets.out.UiPacket;
import com.openrac.common.system.constants.AdminConstants;
import com.openrac.hub.model.GameServer;

/**
 * Keeps the bans, roles and settings of the network, and hands them to every region that enforces
 * them.
 */

public final class PolicyController {
    private static volatile ServerPolicy policy = ServerPolicy.open;
    private static long eligibleUntil; // Under the class lock. When the ban lists behind the policy expire.

    private PolicyController() {}

    /**
     * Replaces every previous rule, including revoked bans.
     * @param update Effective restrictions loaded from storage or the authenticated API.
     */

    public static synchronized void install(AdminCommand update) {
        boolean unchanged = policy.equals(update.policy());

        policy = update.policy();

        // The newly installed policy now guards these memory reservations.
        if (policy.retained() != null) AccountController.getStorage().getReservations().unprotect(policy.retained());

        eligibleUntil = Eligibility.getDeadline(update.message(), System.currentTimeMillis());
        LoginController.enforcePolicy();

        for (GameServer server : ServerController.getServers()) synchronize(server, unchanged);
    }

    /**
     * Hands the policy to a region.
     * @param server A newly registered or already participating region.
     */

    public static synchronized void synchronize(GameServer server) {
        synchronize(server, false);
    }

    /**
     * On an official hub the region is listed once it acknowledges the policy.
     * @param server The region.
     * @param unchanged Whether it already has the same rules.
     */

    private static void synchronize(GameServer server, boolean unchanged) {
        // A server that takes no commands enforces nothing.
        if (!server.hasCapability(AdminConstants.ACTIONS)) return;

        int request = Eligibility.isRequired() ? ServerController.offerPolicy(server, CommandController.createRequestId(), eligibleUntil, unchanged) : 0;
        ServerSnapshot region = server.createSnapshot();
        // Bind grants to the authenticated registration before broadcasting policy.
        String scope = server.hasCapability(AdminConstants.GAME_ACTIONS) ? region.getScope() : "";

        AdminPacket.send(server.getChannel(), AdminOpcode.APPLY,
                new AdminCommand(request, AdminAction.POLICY, server.getId(), "", 0, "", policy.forScope(scope, region.official())));
    }

    /**
     * Turns a client away during maintenance or a ban.
     * @param channel The new client connection.
     * @return Whether admission can continue.
     */

    public static boolean admit(Channel channel) {
        ServerSettings settings = policy.settings();

        // Nothing keeps this client out.
        if (!settings.maintenance() && !policy.limits(0, "", channel.remoteAddress()).banned()) return true;

        channel.writeAndFlush(new UiPacket(Opcodes.Ui.NOTICE, settings.maintenanceMessage())).addListener(ChannelFutureListener.CLOSE);

        return false;
    }

    /**
     * @return The current admission and moderation policy.
     */

    public static ServerPolicy getPolicy() {
        return policy;
    }
}
