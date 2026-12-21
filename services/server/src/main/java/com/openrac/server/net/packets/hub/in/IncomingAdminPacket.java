package com.openrac.server.net.packets.hub.in;

import io.netty.channel.ChannelHandlerContext;
import io.netty.util.AttributeKey;

import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.IncomingPacket;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.out.AdminPacket;
import com.openrac.server.hub.HubController;
import com.openrac.server.hub.RegionAdmin;

/** Accepts actions only on the active, opted-in registration link. */

public final class IncomingAdminPacket extends IncomingPacket<ChannelHandlerContext> {
    private static final AttributeKey<AdminPacket.Reader> fragments = AttributeKey.valueOf(IncomingAdminPacket.class, "fragments");

    /** The player router has no entry for this handler. */

    public IncomingAdminPacket() {
        super(false);
    }

    /**
     * @param context Hub connection.
     * @param payload An action or policy fragment.
     */

    @Override
    public void handle(ChannelHandlerContext context, InputBuffer payload) {
        if (!HubController.accepts(context.channel()) || AdminPacket.opcode(payload) != Admin.Op.APPLY) {
            context.close();
            return;
        }

        context.channel().attr(fragments).setIfAbsent(new AdminPacket.Reader());
        Admin.Command command = context.channel().attr(fragments).get().read(payload, Admin.Command.class, Admin.REPORT_BYTES);
        if (command == null) return;

        // Trust follows the registration channel independently of durable policy.
        if (command.action() == Admin.Action.TRUST) {
            HubController.receiveScores(context.channel(), command.scores());
            return;
        }

        String result = RegionAdmin.apply(command);
        // Policy broadcasts have no individual request awaiting a reply.
        if (command.request() != 0) AdminPacket.send(context.channel(), Admin.Op.ACK, new Admin.Reply(command.request(), result));
    }
}
