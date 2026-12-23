package com.openrac.server.game.modset;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import com.openrac.server.system.constants.ModSetConstants;

import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Checks a mod set before it is stored: zlib-compressed JSON of the launcher's format 1, with only
 * that format's keys. The store therefore cannot be used to host anything else. The launcher's own
 * parser (launcher/core/src/modset.rs) applies the same rules and stays the authority.
 */

public final class ModSetValidator {
    private static final Set<String> SET_KEYS = Set.of("format", "name", "created", "game", "discs", "openrac", "mods", "extras", "manual", "packs", "digest");
    private static final Set<String> MOD_KEYS = Set.of("id", "version", "kind", "source", "sums", "settings");
    private static final Set<String> SOURCE_KEYS = Set.of("url", "path", "tag", "commit");
    private static final Set<String> MANUAL_KEYS = Set.of("id", "version", "name");
    private static final Set<String> PACK_KEYS = Set.of("id", "digest");
    private static final Set<String> KINDS = Set.of("gameplay", "input", "cosmetic", "solo");

    private static final Pattern ID = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");
    private static final Pattern KEY = Pattern.compile("[a-z0-9_]+");
    private static final Pattern VERSION = Pattern.compile("[0-9]+\\.[0-9]+\\.[0-9]+(-[A-Za-z0-9.-]+)?");
    private static final Pattern URL = Pattern.compile("https://github\\.com/[A-Za-z0-9._-]+/[A-Za-z0-9._-]+");
    private static final Pattern PATH = Pattern.compile("[A-Za-z0-9._-]+(/[A-Za-z0-9._-]+)*");
    private static final Pattern TAG = Pattern.compile("[A-Za-z0-9._/-]+");

    private ModSetValidator() {}

    /**
     * Inflates and checks a mod set.
     * @param body The compressed set, as the launcher sent it.
     * @return The hash of its canonical form: two sets that differ only in date share it.
     * @throws InvalidModSetException If the set is damaged, too large or breaks the schema.
     */

    public static String check(byte[] body) throws InvalidModSetException {
        JsonObject set = ModSetReader.read(body);

        checkSet(set);

        return ModSetHash.of(set);
    }

    /**
     * Checks the set's own keys, then each list it holds.
     * @param set The set.
     * @throws InvalidModSetException If it breaks the schema.
     */

    private static void checkSet(JsonObject set) throws InvalidModSetException {
        JsonRules.requireKeys(set, SET_KEYS, "set");

        JsonElement format = set.get("format");

        // A newer format is for a newer store.
        if (format == null || !format.isJsonPrimitive() || !format.getAsJsonPrimitive().isNumber() || format.getAsInt() != ModSetConstants.MODSET_FORMAT)
            throw new InvalidModSetException("format");

        JsonRules.requireText(set, "name", ModSetConstants.MAX_TEXT_LENGTH, true);
        JsonRules.requireText(set, "created", ModSetConstants.MAX_TEXT_LENGTH, true);
        JsonRules.requireMatch(set, "game", ID, ModSetConstants.MAX_ID_LENGTH, true);
        JsonRules.requireText(set, "openrac", ModSetConstants.MAX_TEXT_LENGTH, true);
        JsonRules.requireMatch(set, "digest", JsonRules.HEX, ModSetConstants.MAX_TEXT_LENGTH, false);

        for (JsonElement disc : JsonRules.requireList(set, "discs", ModSetConstants.MAX_DISCS)) {
            // Each disc is a short name, nothing more.
            if (!JsonRules.isText(disc) || !ID.matcher(disc.getAsString()).matches() || disc.getAsString().length() > ModSetConstants.MAX_ID_LENGTH)
                throw new InvalidModSetException("discs");
        }

        for (JsonElement mod : JsonRules.requireList(set, "mods", ModSetConstants.MODSET_MAX_MODS)) checkMod(mod);
        for (JsonElement mod : JsonRules.requireList(set, "extras", ModSetConstants.MODSET_MAX_MODS)) checkMod(mod);
        for (JsonElement mod : JsonRules.requireList(set, "manual", ModSetConstants.MODSET_MAX_MODS)) checkManual(mod);
        for (JsonElement pack : JsonRules.requireList(set, "packs", ModSetConstants.MODSET_MAX_MODS)) checkPack(pack);
    }

    /**
     * Checks a mod a code can install: pinned to a release's checksums or to a commit.
     * @param element The mod's entry.
     * @throws InvalidModSetException If it breaks the schema.
     */

    private static void checkMod(JsonElement element) throws InvalidModSetException {
        JsonObject mod = JsonRules.requireObject(element, "mod");

        JsonRules.requireKeys(mod, MOD_KEYS, "mod");
        JsonRules.requireMatch(mod, "id", ID, ModSetConstants.MAX_ID_LENGTH, true);
        JsonRules.requireMatch(mod, "version", VERSION, ModSetConstants.MAX_TEXT_LENGTH, true);
        JsonRules.requireText(mod, "kind", ModSetConstants.MAX_TEXT_LENGTH, true);

        // Only the four kinds a manifest can declare.
        if (!KINDS.contains(mod.get("kind").getAsString())) throw new InvalidModSetException("kind");

        boolean released = JsonRules.requireHash(mod, "sums", ModSetConstants.CHECKSUM_LENGTH);
        boolean committed = checkSource(mod.get("source"));

        // Without either pin, a code would mean whatever is newest.
        if (!released && !committed) throw new InvalidModSetException("unpinned");

        checkSettings(mod.get("settings"));
    }

    /**
     * Checks where a mod's files come from.
     * @param element The mod's source.
     * @return Whether it names a commit, which pins the files by itself.
     * @throws InvalidModSetException If it breaks the schema.
     */

    private static boolean checkSource(JsonElement element) throws InvalidModSetException {
        JsonObject source = JsonRules.requireObject(element, "source");

        JsonRules.requireKeys(source, SOURCE_KEYS, "source");
        JsonRules.requireMatch(source, "url", URL, ModSetConstants.MAX_VALUE_LENGTH, true);
        JsonRules.requireMatch(source, "tag", TAG, ModSetConstants.MAX_TEXT_LENGTH, false);

        JsonElement path = source.get("path");

        // The empty path is the repository's top.
        if (path != null && (!JsonRules.isText(path) || !isSafePath(path.getAsString()))) throw new InvalidModSetException("path");

        return JsonRules.requireHash(source, "commit", ModSetConstants.COMMIT_LENGTH);
    }

    /**
     * Checks a mod's settings: plain values, none of them an address.
     * @param element The settings, or null when the mod has none.
     * @throws InvalidModSetException If it breaks the schema.
     */

    private static void checkSettings(JsonElement element) throws InvalidModSetException {
        // Most mods keep their defaults.
        if (element == null) return;

        JsonObject settings = JsonRules.requireObject(element, "settings");

        // A manifest declares a handful, not thousands.
        if (settings.size() > ModSetConstants.MAX_SETTINGS) throw new InvalidModSetException("settings");

        for (Map.Entry<String, JsonElement> setting : settings.entrySet()) {
            // Keys follow the manifest's rule.
            if (!KEY.matcher(setting.getKey()).matches() || setting.getKey().length() > ModSetConstants.MAX_ID_LENGTH)
                throw new InvalidModSetException("setting key");

            // Objects and lists are no setting's value.
            if (!setting.getValue().isJsonPrimitive()) throw new InvalidModSetException("setting value");

            JsonPrimitive value = setting.getValue().getAsJsonPrimitive();

            // Long strings or addresses would turn the store into a paste bin.
            if (value.isString() && (value.getAsString().length() > ModSetConstants.MAX_VALUE_LENGTH || value.getAsString().contains("://")))
                throw new InvalidModSetException("setting value");
        }
    }

    /**
     * Checks a mod the code only names: it has no catalogue source.
     * @param element The mod's entry.
     * @throws InvalidModSetException If it breaks the schema.
     */

    private static void checkManual(JsonElement element) throws InvalidModSetException {
        JsonObject mod = JsonRules.requireObject(element, "manual");

        JsonRules.requireKeys(mod, MANUAL_KEYS, "manual");
        JsonRules.requireMatch(mod, "id", ID, ModSetConstants.MAX_ID_LENGTH, true);
        JsonRules.requireMatch(mod, "version", VERSION, ModSetConstants.MAX_TEXT_LENGTH, true);
        JsonRules.requireText(mod, "name", ModSetConstants.MAX_TEXT_LENGTH, true);
    }

    /**
     * Checks a data pack the code only names.
     * @param element The pack's entry.
     * @throws InvalidModSetException If it breaks the schema.
     */

    private static void checkPack(JsonElement element) throws InvalidModSetException {
        JsonObject pack = JsonRules.requireObject(element, "pack");

        JsonRules.requireKeys(pack, PACK_KEYS, "pack");
        JsonRules.requireMatch(pack, "id", ID, ModSetConstants.MAX_ID_LENGTH, true);
        JsonRules.requireMatch(pack, "digest", JsonRules.HEX, ModSetConstants.MAX_TEXT_LENGTH, false);
    }

    /**
     * @param path A folder in a repository.
     * @return Whether it stays inside the repository.
     */

    private static boolean isSafePath(String path) {
        // The empty path is the repository's top.
        if (path.isEmpty()) return true;

        for (String part : path.split("/"))
            // The pattern allows dots, so the climbing names are refused here.
            if (part.equals(".") || part.equals("..")) return false;

        return PATH.matcher(path).matches() && path.length() <= ModSetConstants.MAX_VALUE_LENGTH;
    }
}
