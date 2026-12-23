package com.openrac.common.net.schema;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import com.openrac.common.system.constants.MenuConstants;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The order of the game's own controls, in schema 2. Nothing else about them can change: no
 * addresses, actions, input or labels.
 */

final class NavigationSchema {
    private static final Set<String> CONTROLS = Set.of(
        "online_play:button:connect", "online_play:button:create", "online_play:button:find",
        "online_play:button:city", "online_play:button:stats", "online_play:button:tips",
        "online_play:list:players", "city_select:list:cities",
        "lobby:button:city", "lobby:edit:chat", "lobby:button:find", "lobby:button:create",
        "lobby:button:games", "lobby:button:players",
        "create_game:edit:name", "create_game:choice:map", "create_game:choice:mode",
        "create_game:choice:players", "create_game:choice:friends", "create_game:choice:clan",
        "create_game:choice:local", "create_game:choice:time", "create_game:button:options",
        "create_game:button:create", "player:button:join", "player:button:actions",
        "staging:button:start", "staging:button:details", "staging:list:players",
        "picker:choice:team", "picker:choice:skin", "chat:button:shift", "chat:button:caps",
        "chat:button:space", "chat:button:done", "chat:button:delete"
    );

    private NavigationSchema() {}

    /**
     * @param value The description's navigation field.
     */

    static void validate(JsonElement value) {
        JsonFields.require(value != null && value.isJsonObject() && !value.getAsJsonObject().isEmpty(), "navigation");

        for (Map.Entry<String, JsonElement> surface : value.getAsJsonObject().entrySet()) validateSurface(surface.getKey(), surface.getValue());
    }

    /**
     * @param surface The native screen's name.
     * @param controls Its controls, in Tab order.
     */

    private static void validateSurface(String surface, JsonElement controls) {
        Set<String> seen = new HashSet<>();

        JsonFields.require(JsonFields.isIdentifier(surface), "surface");

        for (JsonElement entry : JsonFields.readList(controls, MenuConstants.MAX_CONTROLS)) {
            JsonObject control = JsonFields.readObject(entry, "kind", "key");
            String key = JsonFields.readIdentifier(control, "key");
            String reference = surface + ":" + JsonFields.readIdentifier(control, "kind") + ":" + key;

            JsonFields.require(CONTROLS.contains(reference) && seen.add(key), "native control");
        }

        JsonFields.require(!seen.isEmpty(), "empty navigation");
    }
}
