package com.openrac.server.controllers;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.menus.UiMenus;
import com.openrac.common.net.packets.out.UiPacket;
import com.openrac.common.net.schema.JsonFields;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.session.Session;
import com.openrac.server.game.ui.UiDescription;
import com.openrac.server.game.ui.UiHook;
import com.openrac.server.game.ui.UiRegistry;

import java.nio.file.Path;

/**
 * Serves the screens a game's multiplayer menus show: one description per game family. A host's
 * own program may send others, and answer what players choose on them.
 */

public final class UiController {
    private static final UiRegistry registry = new UiRegistry();

    private UiController() {}

    /**
     * Reads the host's own descriptions.
     * @param directory The directory they are in; a missing one holds nothing.
     */

    public static void load(Path directory) {
        registry.load(directory);
    }

    /**
     * Sends a session its family's description, remembering the family for its actions.
     * @param session The asking session.
     * @param family The session's game family.
     * @param schema The newest description schema its client reads.
     */

    public static void handleGet(Session session, String family, int schema) {
        session.getUi().open(family, schema);

        UiDescription description = registry.find(family);

        // No description: the client keeps the game's own screens.
        session.send(description == null ? new UiPacket(0, new byte[0]) : description.createPacket(schema));

        UiHook.notifyOpened(session);
    }

    /**
     * Answers a server action a player chose with the description's notice for it, if any, and
     * tells the host's own program.
     * @param session The session that chose it.
     * @param key The action's key.
     * @param value The value chosen.
     * @param text What the player typed for it, empty for an action that takes no text.
     */

    public static void handleAction(Session session, String key, int value, String text) {
        // A session that never asked for screens has none to choose on.
        boolean valid = session.getUi().getFamily() != null && JsonFields.isIdentifier(key);

        // The program behind a host's pages knows its own keys.
        boolean asked = valid && UiHook.notifyChosen(session, key, value, text);
        UiDescription description = valid ? registry.find(session.getUi().getFamily()) : null;

        // An action named like an administration command only finds a notice.
        if (description == null || !description.notices().containsKey(key)) {
            // The host's own program may know the action.
            if (!asked) Log.info("UI drop=unknown-action session=" + session.getId());
            return;
        }

        Log.info("UI notice session=" + session.getId() + " key=" + key + " value=" + value);
        session.send(new UiPacket(Opcodes.Ui.NOTICE, description.notices().get(key)));
    }

    /**
     * @return The descriptions as the operator's panel lists them.
     */

    public static UiMenus getMenus() {
        return registry.getMenus();
    }
}
