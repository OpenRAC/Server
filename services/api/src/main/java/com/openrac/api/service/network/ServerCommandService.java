package com.openrac.api.service.network;

import com.openrac.api.model.auth.StaffPrincipal;
import com.openrac.api.model.request.RoomAddress;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.hub.HubLink;
import com.openrac.api.service.staff.AuthorityService;
import com.openrac.api.utils.ServerSnapshots;
import com.openrac.common.database.Sql;
import com.openrac.common.net.packets.model.admin.AdminAction;
import com.openrac.common.net.packets.model.admin.AdminCommand;
import com.openrac.common.net.packets.model.admin.ServerNotice;
import com.openrac.common.net.packets.model.servers.ServerMember;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;
import com.openrac.common.system.constants.AdminConstants;

/**
 * Has a server act at once. Nothing is stored but the audit, and an unconfirmed command counts as failed.
 */

public final class ServerCommandService {
    private static final String CONFIRMED = "OK";
    private static final String MISSING_SUFFIX = "NOT_FOUND";

    private final NetworkService network;
    private final HubLink hub;
    private final AuthorityService authority;

    /**
     * @param network What the hub last said.
     * @param hub Passes commands to the servers.
     * @param authority Decides who may act where, and on whom.
     */

    public ServerCommandService(NetworkService network, HubLink hub, AuthorityService authority) {
        this.network = network;
        this.hub = hub;
        this.authority = authority;
    }

    /**
     * Has a server take no new rooms, before it restarts.
     * @param sql The request's transaction.
     * @param actor The operator.
     * @param id The server's registration.
     */

    public void drain(Sql sql, StaffPrincipal actor, long id) {
        ServerSnapshot server = getManagedServer(sql, actor, id);
        execute(new AdminCommand(0, AdminAction.DRAIN, server.id(), "", 0, "", null));
    }

    /**
     * Shows a message to everyone on a server.
     * @param sql The request's transaction.
     * @param actor The operator.
     * @param id The server's registration.
     * @param notice The message.
     */

    public void sendNotice(Sql sql, StaffPrincipal actor, long id, ServerNotice notice) {
        ServerSnapshot server = getManagedServer(sql, actor, id);
        // An older server reads only the plain text.
        execute(new AdminCommand(0, AdminAction.NOTICE, server.id(), "", 0, notice.text(), null, null, notice));
    }

    /**
     * Ends a room and sends its players to the lobby.
     * @param sql The request's transaction.
     * @param actor The operator.
     * @param room The room.
     */

    public void closeRoom(Sql sql, StaffPrincipal actor, RoomAddress room) {
        ServerSnapshot server = getManagedServer(sql, actor, room.server());
        execute(new AdminCommand(0, AdminAction.CLOSE, server.id(), room.code(), 0, "", null));
    }

    /**
     * Removes one player from a room.
     * @param sql The request's transaction.
     * @param actor The operator.
     * @param room The room.
     * @param handle The player's account, or a guest's session.
     */

    public void kick(Sql sql, StaffPrincipal actor, RoomAddress room, String handle) {
        ServerSnapshot server = getManagedServer(sql, actor, room.server());
        ServerMember subject = ServerSnapshots.getMembers(server).stream()
                .filter(member -> member.room().equals(room.code()) && ServerSnapshots.getHandle(member).equals(handle)).findFirst()
                .orElseThrow(ApiException::missing);
        authority.requireAuthorityOver(sql, actor, subject.account(), server.getScope());
        execute(new AdminCommand(0, AdminAction.KICK, server.id(), room.code(), subject.session(), "", null));
    }

    /**
     * @param sql The request's transaction.
     * @param actor The operator.
     * @param id A server's registration.
     * @return The server, which the operator covers and which takes commands.
     */

    private ServerSnapshot getManagedServer(Sql sql, StaffPrincipal actor, long id) {
        ServerSnapshot server = network.getServer(id);
        authority.getAppointment(sql, actor.id()).require(server.getScope());
        // A community server can keep the network's staff out.
        if (!ServerSnapshots.hasCapability(server, AdminConstants.ACTIONS))
            throw new ApiException(409, "ACTIONS_DISABLED", "This server does not accept actions.");

        return server;
    }

    /**
     * @param command An authorized command.
     */

    private void execute(AdminCommand command) {
        String result = hub.execute(command);
        // The room or the player may have left meanwhile.
        if (!result.equals(CONFIRMED))
            throw new ApiException(result.endsWith(MISSING_SUFFIX) ? 404 : 409, result, "The server did not confirm this action.");
    }
}
