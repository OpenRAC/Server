package com.openrac.server.game.ui;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.net.packets.model.menus.UiMenu;
import com.openrac.common.net.packets.model.menus.UiMenus;
import com.openrac.common.system.constants.AdminConstants;
import com.openrac.common.utils.logger.Log;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The descriptions this server has: the host's own files, and the built-in ones that describe a
 * game's menus as they are.
 */

public final class UiRegistry {
    private static final String EXTENSION = ".json";

    private final Map<String, UiDescription> descriptions = new ConcurrentHashMap<>(); // By file name without extension.
    private final Set<String> invalid = ConcurrentHashMap.newKeySet();

    /**
     * Reads every description in a directory, each named after a family ("rac3-pal-1") or a game
     * ("rac3"). A file that is not a valid description is logged and left out.
     * @param directory The directory; a missing one holds nothing.
     */

    public void load(Path directory) {
        descriptions.clear();
        invalid.clear();

        // Hosts that customise nothing need no directory.
        if (!Files.isDirectory(directory)) return;

        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "*" + EXTENSION)) {
            for (Path file : files) loadFile(file);
        } catch (IOException exception) {
            Log.error("Cannot read UI descriptions in " + directory + ": " + exception.getMessage() + ".");
        }
    }

    /**
     * Reads one description file.
     * @param file The file.
     */

    private void loadFile(Path file) {
        String fileName = file.getFileName().toString();
        String name = fileName.substring(0, fileName.length() - EXTENSION.length());

        try {
            UiDescription description = UiDescription.parse(Files.readString(file, StandardCharsets.UTF_8), file.toString());

            // A family falls back past an invalid file.
            if (description == null) {
                invalid.add(name);
                return;
            }

            descriptions.put(name, description);
            Log.info("UI description " + name + " (revision " + description.revision() + ") loaded.");
        } catch (IOException exception) {
            invalid.add(name);
            Log.error("UI drop=unreadable file=" + file + " " + exception.getMessage());
        }
    }

    /**
     * Finds a family's description: its own file, its game's file, then its game's built-in one.
     * @param family The game family ("rac3-pal-1").
     * @return The description, or null when there is none.
     */

    public UiDescription find(String family) {
        // A family names its game first: "rac3-pal-1" is a rac3 disc.
        String game = family.contains("-") ? family.substring(0, family.indexOf('-')) : family;

        // A host's file for one family wins over its game's.
        if (descriptions.containsKey(family)) return descriptions.get(family);
        // A file for every disc of the game.
        if (descriptions.containsKey(game)) return descriptions.get(game);

        return readBuiltIn(game);
    }

    /**
     * Reads a game's built-in description.
     * @param game The game ("rac3").
     * @return The description, or null when the server has none for that game.
     */

    private static UiDescription readBuiltIn(String game) {
        try (InputStream stream = UiRegistry.class.getResourceAsStream("/ui/" + game + EXTENSION)) {
            // Only some games have their menus described.
            if (stream == null) return null;

            return UiDescription.parse(new String(stream.readAllBytes(), StandardCharsets.UTF_8), "built-in " + game);
        } catch (IOException exception) {
            Log.error("Cannot read the built-in UI description of " + game + ": " + exception.getMessage() + ".");
            return null;
        }
    }

    /**
     * Describes one entry of that list.
     * @param name The game or family.
     * @param source Whether it is a file or built in.
     * @param description The description, or null for an invalid file.
     * @return The entry.
     */

    private static UiMenu createMenu(String name, String source, UiDescription description) {
        // Invalid files never supply text to the administration link.
        if (description == null) return new UiMenu(name, source, "INVALID", 0, "");

        return new UiMenu(name, source, "VALID", description.revision(), new String(description.json(), StandardCharsets.UTF_8));
    }

    /**
     * Lists the descriptions for the operator's panel, without their notices.
     * @return As many as one message holds, and whether there are more.
     */

    public UiMenus getMenus() {
        List<UiMenu> menus = new ArrayList<>();

        // A rejected game file still falls back to the built-in menu.
        for (OnlineGame game : OnlineGame.values())
            if (!descriptions.containsKey(game.getKey())) menus.add(createMenu(game.getKey(), "BUILTIN", readBuiltIn(game.getKey())));

        Set<String> names = new TreeSet<>(descriptions.keySet());

        names.addAll(invalid);

        for (String name : names) {
            // Never publish a filesystem path or an unbounded directory.
            if (!name.matches("[A-Za-z0-9_-]{1,32}")) continue;
            // The hub takes this many and shows that some are missing.
            if (menus.size() == AdminConstants.MAX_MENUS) return new UiMenus(menus, true);

            menus.add(createMenu(name, "FILE", descriptions.get(name)));
        }

        return new UiMenus(menus, false);
    }
}
