package com.openrac.hub.controllers;

import com.openrac.common.database.accounts.StoredAccount;
import com.openrac.common.net.packets.model.menus.UiMenuRequest;
import com.openrac.common.net.packets.model.menus.UiMenus;
import com.openrac.common.net.packets.model.players.DirectoryPlayer;
import com.openrac.common.net.packets.model.players.PlayerDirectory;
import com.openrac.common.net.packets.model.servers.NetworkSnapshot;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;
import com.openrac.hub.database.MemoryHubStorage;
import com.openrac.hub.model.GameServer;

import java.nio.BufferUnderflowException;
import java.util.List;
import java.util.UUID;

/**
 * What the API reads of the whole network over its private link.
 */

public final class NetworkController {
    // Listing ids and event cursors start over with every hub.
    private static final String boot = UUID.randomUUID().toString();

    private NetworkController() {}

    /**
     * @param cursor The last event the caller has seen.
     * @return Registrations, hub logins, unseen events and waiting decisions.
     */

    public static NetworkSnapshot createSnapshot(long cursor) {
        List<ServerSnapshot> servers = ServerController.getServers().stream().map(GameServer::createSnapshot).toList();

        return new NetworkSnapshot(boot, servers, LoginController.getLogins(), TelemetryController.getEvents(cursor), SubmissionController.getPending());
    }

    /**
     * @return Public profiles of a hub without a database, for a separate API.
     */

    public static PlayerDirectory createDirectory() {
        // A shared database already holds every identity.
        if (!(AccountController.getStorage() instanceof MemoryHubStorage memory)) throw new BufferUnderflowException();

        return new PlayerDirectory(boot, memory.getAccounts().findAll().stream().map(NetworkController::createPlayer).toList(),
                memory.getIdentities().findEntries());
    }

    /**
     * @param account A stored account.
     * @return Its public profile.
     */

    private static DirectoryPlayer createPlayer(StoredAccount account) {
        return new DirectoryPlayer(account.row().id(), account.row().name(), account.playerKey(), account.created().toEpochMilli(),
                account.login() == null ? 0 : account.login().toEpochMilli());
    }

    /**
     * Finds one server's menus, which are too large to go along with every heartbeat.
     * @param request The hub's current boot and a listing id.
     * @return The publication, empty for a server that has none.
     */

    public static UiMenus getMenus(UiMenuRequest request) {
        GameServer server = isCurrent(request.boot()) ? ServerController.find(request.server()) : null;

        return server == null || server.getMenus() == null ? new UiMenus(null, false) : server.getMenus();
    }

    /**
     * @param claimed The boot a caller's ids belong to.
     * @return Whether that is this process.
     */

    static boolean isCurrent(String claimed) {
        return boot.equals(claimed);
    }
}
