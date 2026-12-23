package com.openrac.server.ui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

import com.openrac.net.MenuSchema;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.out.UiPacket;
import com.openrac.server.Session;
import com.openrac.utils.logger.Log;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Serves the screens a game's multiplayer menus show: one UI description per game family, read
 * from the configured directory or the built-in one of the family's game, which matches the game's
 * own menus. A description's "server" block stays here: its notices answer the actions players choose.
 */

public class UiController {
    private static final Map<String, Description> descriptions = new ConcurrentHashMap<>(); // By file stem.

    private static final Set<String> invalid = ConcurrentHashMap.newKeySet();

    private UiController() {}

    /**
     * Reads every description in a directory, keyed by file stem: a family ("rac3-pal-1") or a game ("rac3").
     * A file that is not a valid description is logged and left out.
     * @param directory The directory to read; a missing one holds nothing.
     */

    public static void load(Path directory) {
        descriptions.clear();
        invalid.clear();

        // Hosts that customise nothing need no directory.
        if (!Files.isDirectory(directory)) return;

        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "*.json")) {
            for (Path file : files) {
                try {
                    load(file, Files.readString(file, StandardCharsets.UTF_8));
                } catch (IOException exception) {
                    invalid.add(stem(file));
                    Log.error("UI drop=unreadable file=" + file + " " + exception.getMessage());
                }
            }
        } catch (IOException exception) {
            Log.error("Cannot read UI descriptions in " + directory + ": " + exception.getMessage() + ".");
        }
    }

    /**
     * Reads one description file and keeps it under its stem when it is valid.
     * @param file The file, for its stem and the log.
     * @param text Its contents.
     */

    private static void load(Path file, String text) {
        String stem = stem(file);
        Description description = parse(text, file.toString());

        // A family falls back past an invalid file.
        if (description == null) {
            invalid.add(stem);
            return;
        }

        descriptions.put(stem, description);
        Log.info("UI description " + stem + " (revision " + description.revision() + ") loaded.");
    }

    /**
     * @param file Menu file.
     * @return Its local lookup key.
     */

    private static String stem(Path file) {
        String name = file.getFileName().toString();
        return name.substring(0, name.length() - ".json".length());
    }

    /** @return A bounded registration snapshot without server-only notices. */

    public static Admin.Menus menus() {
        List<Admin.Menu> items = new ArrayList<>();
        // A rejected game file still falls back to the built-in menu.
        if (!descriptions.containsKey("rac3")) items.add(menu("rac3", "BUILTIN", builtIn("rac3")));

        Set<String> names = new TreeSet<>(descriptions.keySet());
        names.addAll(invalid);
        for (String family : names) {
            // Never publish a filesystem path or an unbounded directory.
            if (!family.matches("[A-Za-z0-9_-]{1,32}")) continue;

            if (items.size() == Admin.MAX_MENUS) return new Admin.Menus(items, true);

            items.add(menu(family, "FILE", descriptions.get(family)));
        }
        return new Admin.Menus(items, false);
    }

    /**
     * @param family Public game or family.
     * @param source File or packaged fallback.
     * @param description Validated client projection or null.
     * @return Safe fields for operator inspection.
     */

    private static Admin.Menu menu(String family, String source, Description description) {
        // Invalid files never supply text to the administration link.
        if (description == null) return new Admin.Menu(family, source, "INVALID", 0, "");

        return new Admin.Menu(family, source, "VALID", description.revision(), new String(description.json(), StandardCharsets.UTF_8));
    }

    /**
     * Sends a session its family's description, remembering the family for its actions. A host's
     * own program may send another one after it.
     * @param session The asking session.
     * @param family The session's game family.
     * @param schema The newest description schema its client reads.
     */

    public static void handleGet(Session session, String family, int schema) {
        session.setUi(family, schema);

        Description description = find(family);

        // No description: the client keeps the game's own screens.
        if (description == null) {
            session.send(new UiPacket(0, new byte[0]));
        } else {
            description.send(session);
        }

        UiHook.opened(session);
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
        // A session that never asked for screens has no description.
        Description description = session.getUiFamily() == null ? null : find(session.getUiFamily());

        // The program behind a host's pages knows its own keys.
        boolean asked = session.getUiFamily() != null && MenuSchema.identifier(key) && UiHook.chosen(session, key, value, text);

        /* Even an action named like an administration command only looks up a notice. */
        if (description == null || !MenuSchema.identifier(key) || !description.notices().containsKey(key)) {
            if (!asked) Log.info("UI drop=unknown-action session=" + session.getId());
            return;
        }
        Log.info("UI notice session=" + session.getId() + " key=" + key + " value=" + value);
        session.send(new UiPacket(Opcodes.Ui.NOTICE, description.notices().get(key)));
    }

    /**
     * Parses and checks a description: its client part a validated object within the wire limit,
     * its server part a map of notices.
     * @param text The file's JSON.
     * @param source The file's name, for the log.
     * @return The description, or null when it is invalid.
     */

    static Description parse(String text, String source) {
        try {
            JsonObject client = MenuSchema.parse(text);
            JsonElement server = client.remove("server");

            return describe(client, UiSchema.readNotices(server));
        } catch (IOException | JsonParseException | IllegalStateException | ArithmeticException | NumberFormatException exception) {
            Log.error("UI drop=invalid-description file=" + source + " " + exception.getMessage());
            return null;
        }
    }

    /**
     * Checks a description's client part and encodes it.
     * @param client The client part.
     * @param notices The lines answering its actions.
     * @return The description.
     * @throws RuntimeException If it breaks the schema or the wire limit.
     */

    static Description describe(JsonObject client, Map<String, String> notices) {
        int revision = MenuSchema.validate(client);
        byte[] json = client.toString().getBytes(StandardCharsets.UTF_8);

        // Clients refuse larger descriptions whole.
        if (json.length > NetworkConstants.MAX_UI_LENGTH) throw new JsonParseException(json.length + " bytes, over " + NetworkConstants.MAX_UI_LENGTH);

        return new Description(revision, json, MenuSchema.basic(client).toString().getBytes(StandardCharsets.UTF_8), notices);
    }

    /**
     * Finds a family's description: its own file, its game's file, then its game's built-in one.
     * @param family The game family ("rac3-pal-1").
     * @return The description, or null when there is none.
     */

    private static Description find(String family) {
        // A family names its game first: "rac3-pal-1" is a rac3 disc.
        String game = family.contains("-") ? family.substring(0, family.indexOf('-')) : family;

        // A host's file for one family wins over its game's.
        if (descriptions.containsKey(family)) return descriptions.get(family);

        // A file for every disc of the game.
        if (descriptions.containsKey(game)) return descriptions.get(game);

        return builtIn(game);
    }

    /**
     * Reads a game's built-in description, which describes its menus as they are.
     * @param game The game ("rac3").
     * @return The description, or null when the server has none for that game.
     */

    private static Description builtIn(String game) {
        try (InputStream stream = UiController.class.getResourceAsStream("/ui/" + game + ".json")) {
            // Only some games have their menus described.
            if (stream == null) return null;

            return parse(new String(stream.readAllBytes(), StandardCharsets.UTF_8), "built-in " + game);
        } catch (IOException exception) {
            Log.error("Cannot read the built-in UI description of " + game + ": " + exception.getMessage() + ".");
            return null;
        }
    }

    /**
     * A loaded description: its revision, the JSON clients get, and the notices answering its actions.
     * @param revision The host's number for this description.
     * @param json The client part, UTF-8 JSON.
     * @param basic The same for a client from before the server's own pages.
     * @param notices The lines sent back per action key.
     */

    record Description(int revision, byte[] json, byte[] basic, Map<String, String> notices) {
        void send(Session session) {
            session.send(new UiPacket(revision, session.getUiSchema() >= NetworkConstants.UI_PAGES ? json : basic));
        }
    }
}
