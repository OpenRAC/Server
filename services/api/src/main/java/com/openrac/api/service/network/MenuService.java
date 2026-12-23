package com.openrac.api.service.network;

import com.google.gson.JsonObject;

import com.openrac.api.model.message.network.MenuResponse;
import com.openrac.api.model.message.network.MenusResponse;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.hub.HubLink;
import com.openrac.api.utils.ServerSnapshots;
import com.openrac.common.net.packets.model.menus.UiMenu;
import com.openrac.common.net.packets.model.menus.UiMenuRequest;
import com.openrac.common.net.packets.model.menus.UiMenus;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;
import com.openrac.common.net.schema.JsonFields;
import com.openrac.common.net.schema.MenuSchema;
import com.openrac.common.system.constants.AdminConstants;

import java.io.IOException;
import java.util.List;

/**
 * Shows the menus a server adds to its players' game.
 */

public final class MenuService {
    private static final String VALID = "VALID";
    private static final String INVALID = "INVALID";

    private final NetworkService network;
    private final HubLink hub;

    /**
     * @param network What the hub last said.
     * @param hub Asks a server for its menus.
     */

    public MenuService(NetworkService network, HubLink hub) {
        this.network = network;
        this.hub = hub;
    }

    /**
     * @param id A server's registration.
     * @return Its menus, each checked again here.
     */

    public MenusResponse getMenus(long id) {
        String boot = network.getSnapshot().boot();
        ServerSnapshot server = network.getServer(id);
        // An older server has menus but cannot send them.
        if (!ServerSnapshots.hasCapability(server, AdminConstants.UI_DESCRIPTIONS)) return new MenusResponse(server.id(), "UNSUPPORTED", List.of(), false);

        UiMenus menus = hub.menus(new UiMenuRequest(boot, server.id()));
        // The server may have left since the last snapshot.
        if (menus.items() == null) throw ApiException.unavailable();

        return new MenusResponse(server.id(), "AVAILABLE", menus.items().stream().map(MenuService::describe).toList(), menus.truncated());
    }

    /**
     * Never shows the contents of a menu the game would refuse.
     * @param menu A menu as the server sent it.
     * @return It as staff see it.
     */

    private static MenuResponse describe(UiMenu menu) {
        JsonObject description = VALID.equals(menu.validation()) ? parse(menu) : null;
        return new MenuResponse(menu.family(), menu.source(), menu.revision(), description == null ? INVALID : VALID, description);
    }

    /**
     * @param menu A menu its server calls valid.
     * @return Its contents, or null when they are not what the server claims.
     */

    private static JsonObject parse(UiMenu menu) {
        try {
            JsonObject description = JsonFields.parse(menu.json());
            // The fingerprint and the contents must belong together.
            return MenuSchema.validate(description) == menu.revision() ? description : null;
        } catch (IOException | RuntimeException invalid) {
            // One broken menu must not hide the other games' menus.
            return null;
        }
    }
}
