package com.openrac.server.net.packets.hub.in;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.util.AttributeKey;

import com.openrac.common.net.codec.AdminMessageReader;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.RoutedPacket;
import com.openrac.common.net.packets.model.admin.AdminAction;
import com.openrac.common.net.packets.model.admin.AdminCommand;
import com.openrac.common.net.packets.model.admin.AdminOpcode;
import com.openrac.common.net.packets.model.admin.AdminReply;
import com.openrac.common.net.packets.out.AdminPacket;
import com.openrac.common.system.constants.AdminConstants;
import com.openrac.server.controllers.HubController;
import com.openrac.server.controllers.RegionController;
import com.openrac.server.net.hub.HubTrust;

/**
 * Reads the hub's orders, on the active link of a region that agreed to them.
 */

public final class IncomingAdminPacket extends RoutedPacket<ChannelHandlerContext> {
    private static final AttributeKey<AdminMessageReader> fragments = AttributeKey.valueOf(IncomingAdminPacket.class, "fragments");

    /**
     * Creates the packet; the link is the server's own, so it needs no introduction or limit.
     */

    public IncomingAdminPacket() {
        super(false);
    }

    /**
     * Puts an order's fragments together, then carries it out and acknowledges it.
     * @param connection The link to the hub.
     * @param payload One fragment.
     */

    @Override
    public void handle(ChannelHandlerContext connection, InputBuffer payload) {
        Channel link = connection.channel();

        // Nobody else may give this server orders.
        if (!HubController.isManaging(link) || AdminOpcode.read(payload) != AdminOpcode.APPLY) {
            connection.close();
            return;
        }

        link.attr(fragments).setIfAbsent(new AdminMessageReader());

        AdminCommand command = link.attr(fragments).get().read(payload, AdminCommand.class, AdminConstants.REPORT_BYTES);

        // The rest is still on its way.
        if (command == null) return;

        // Trust follows the registration channel independently of durable policy.
        if (command.action() == AdminAction.TRUST) {
            HubTrust.receive(link, command.scores());
            return;
        }

        String result = RegionController.apply(command);

        // Policy broadcasts have no individual request awaiting a reply.
        if (command.request() != 0) AdminPacket.send(link, AdminOpcode.ACK, new AdminReply(command.request(), result));
    }
}
