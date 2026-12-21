package com.openrac.server.hub;

import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.out.UiPacket;
import com.openrac.server.Constants;
import com.openrac.server.Session;
import com.openrac.server.SessionRegistry;
import com.openrac.server.chat.LobbyRooms;
import com.openrac.server.moderation.AdminService;
import com.openrac.server.party.Party;
import com.openrac.server.party.PartyController;
import com.openrac.system.Environment;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** Administrative operations are available only to a consenting region's hub handler. */

public final class RegionAdmin {
    public static volatile boolean draining;
    private static volatile Admin.Policy policy = Admin.Policy.open;

    /** @return Whether this deployment follows hub actions. */

    public static boolean enabled() {
        return Constants.MODE == Mode.ALL || Environment.getBoolean("ADMIN_ACTIONS", false);
    }

    /**
     * @param command Operation received from this server's authenticated hub.
     * @return Status to acknowledge.
     */

    public static String apply(Admin.Command command) {
        if (!enabled()) return "ACTIONS_DISABLED";

        synchronized (PartyController.class) {
            switch (command.action()) {
                case GAME_RESULT -> AdminService.result(command);
                case DRAIN -> draining = true;
                case NOTICE -> {
                    // Older APIs supply only the message.
                    if (command.notice() == null) announce(command.message());
                    else for (Session session : SessionRegistry.members()) deliver(session, command.notice());
                }
                case KICK, CLOSE -> {
                    return PartyController.moderate(command);
                }
                case POLICY -> {
                    Admin.Settings before = policy.settings();
                    policy = command.policy();
                    // Include held sessions so a resume cannot evade a ban.
                    for (Session session : SessionRegistry.members()) {
                        if (session.refreshLimits()) continue;

                        session.metrics.disconnect = "BANNED";
                        PartyController.leave(session);
                        session.close();
                    }
                    for (Party room : PartyController.parties()) AdminService.roster(room.getMembers());
                    for (Session member : SessionRegistry.members()) {
                        List<Session> lobby = LobbyRooms.members(member);
                        if (!lobby.isEmpty() && lobby.getFirst() == member) AdminService.roster(lobby);
                    }
                    Admin.Settings next = policy.settings();
                    if (!before.equals(next)) announce(next.maintenance() ? next.maintenanceMessage() : next.motd());
                }
            }
        }
        return "OK";
    }

    /**
     * @param session Recipient on this region.
     * @param notice Validated operator notice.
     */

    public static void deliver(Session session, Admin.Notice notice) {
        // Only negotiated clients read the structured trailer.
        if ((session.extensions() & NetworkConstants.EXT_NOTICES) != 0) {
            session.send(new UiPacket(notice));
            return;
        }

        // The fixed client reads into a 257-byte NUL-terminated buffer.
        String text = notice.text();
        int start = 0;
        int bytes = 0;
        for (int i = 0; i < text.length();) {
            int next = i + Character.charCount(text.codePointAt(i));
            int size = text.substring(i, next).getBytes(StandardCharsets.UTF_8).length;
            // Split only at complete Unicode scalars.
            if (bytes + size > NetworkConstants.LEGACY_NOTICE_BYTES) {
                session.send(new UiPacket(Opcodes.Ui.NOTICE, text.substring(start, i)));
                start = i;
                bytes = 0;
            }
            bytes += size;
            i = next;
        }
        session.send(new UiPacket(Opcodes.Ui.NOTICE, text.substring(start)));
    }

    /** Uses the existing UI notice so clients need no new packets. */

    private static void announce(String message) {
        if (message.isEmpty()) return;

        for (Session session : SessionRegistry.members()) session.send(new UiPacket(Opcodes.Ui.NOTICE, message));
    }

    /**
     * @param channel Client attempting HELLO.
     * @return Whether this client may take a slot.
     */

    public static boolean admit(Channel channel) {
        Admin.Settings settings = policy.settings();
        if (settings.maintenance()) {
            channel.writeAndFlush(new UiPacket(Opcodes.Ui.NOTICE, settings.maintenanceMessage())).addListener(ChannelFutureListener.CLOSE);
            return false;
        }
        if (policy.limits(0, "", channel.remoteAddress()).banned() || settings.maxPlayers() > 0 && SessionRegistry.getCount() >= settings.maxPlayers()) {
            channel.close();
            return false;
        }
        return true;
    }

    /** @return Whether hosts may open another room. */

    public static boolean canHost() {
        Admin.Settings settings = policy.settings();
        return !draining && !settings.maintenance() && (settings.maxRooms() == 0 || PartyController.getCount() < settings.maxRooms());
    }

    /** @return Current policy for identification and resume. */

    public static Admin.Policy policy() {
        return policy;
    }
}
