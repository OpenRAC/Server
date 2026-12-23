package com.openrac.server.controllers;

import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.admin.AdminCommand;
import com.openrac.common.net.packets.model.policy.ServerPolicy;
import com.openrac.common.net.packets.model.policy.ServerSettings;
import com.openrac.common.net.packets.out.UiPacket;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.Mode;
import com.openrac.server.system.constants.Constants;
import com.openrac.server.system.constants.ModerationConstants;

import java.util.List;

/**
 * Carries out what the hub orders on a region that agreed to it, and holds the policy it set: who
 * is banned, how many may play, and whether new rooms may open.
 */

public final class RegionController {
    private static volatile ServerPolicy policy = ServerPolicy.open;
    private static volatile boolean draining; // No new rooms, so the server empties before a restart.

    private RegionController() {}

    /**
     * Carries out an order.
     * @param command The order, from this server's authenticated hub.
     * @return The status to acknowledge it with.
     */

    public static String apply(AdminCommand command) {
        // Only a server that opted in takes the hub's orders.
        if (!isManaged()) return "ACTIONS_DISABLED";

        synchronized (PartyController.class) {
            switch (command.action()) {
                case GAME_RESULT -> HubActionController.complete(command);
                case DRAIN -> draining = true;
                case NOTICE -> {
                    // Older APIs supply only the message.
                    if (command.notice() == null) NoticeController.announce(command.message());
                    else NoticeController.announce(command.notice());
                }
                case KICK, CLOSE -> {
                    return PartyController.moderate(command);
                }
                case POLICY -> applyPolicy(command.policy());
            }
        }

        return "OK";
    }

    /**
     * Puts a new policy in force for everybody online.
     * @param next The policy.
     */

    private static void applyPolicy(ServerPolicy next) {
        ServerSettings before = policy.settings();

        policy = next;

        // Include held sessions so a resume cannot evade a ban.
        for (Session session : SessionController.getSessions()) {
            // No rule bans this one.
            if (session.getAccess().refresh()) continue;

            session.getMetrics().setDisconnect("BANNED");
            MembershipController.leave(session);
            session.close();
        }

        refreshRosters();

        ServerSettings settings = next.settings();

        // Players only hear of what changed.
        if (!before.equals(settings)) NoticeController.announce(settings.maintenance() ? settings.maintenanceMessage() : settings.motd());
    }

    /**
     * Sends every room and lobby its roster again, since ranks may have changed.
     */

    private static void refreshRosters() {
        for (Party room : PartyController.getParties()) RoleController.sendRoster(room.getMembers());

        for (Session member : SessionController.getSessions()) {
            List<Session> lobby = LobbyController.getMembers(member);

            // Its first player stands for the whole lobby.
            if (!lobby.isEmpty() && lobby.getFirst() == member) RoleController.sendRoster(lobby);
        }
    }

    /**
     * Turns away a client before it has said who it is, saying why during maintenance.
     * @param channel The client's connection.
     * @return Whether the client may take a slot.
     */

    public static boolean admit(Channel channel) {
        ServerSettings settings = policy.settings();

        // Maintenance keeps everybody out.
        if (settings.maintenance()) {
            channel.writeAndFlush(new UiPacket(Opcodes.Ui.NOTICE, settings.maintenanceMessage())).addListener(ChannelFutureListener.CLOSE);
            return false;
        }

        boolean full = settings.maxPlayers() > 0 && SessionController.getCount() >= settings.maxPlayers();

        // Neither is worth a slot to explain.
        if (full || policy.limits(0, "", channel.remoteAddress()).banned()) {
            channel.close();
            return false;
        }

        return true;
    }

    /**
     * @return Whether hosts may open another room.
     */

    public static boolean canHost() {
        ServerSettings settings = policy.settings();
        boolean room = settings.maxRooms() == 0 || PartyController.getCount() < settings.maxRooms();

        return !draining && !settings.maintenance() && room;
    }

    /**
     * @return Whether this deployment follows the hub's orders.
     */

    public static boolean isManaged() {
        return Constants.MODE == Mode.ALL || ModerationConstants.ADMIN_ACTIONS;
    }

    /**
     * @return Whether the server is emptying before a restart.
     */

    public static boolean isDraining() {
        return draining;
    }

    /**
     * @return The policy in force.
     */

    public static ServerPolicy getPolicy() {
        return policy;
    }
}
