package com.openrac.api.controllers;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffTestBase;
import com.openrac.api.model.auth.Role;

import java.util.Map;

/**
 * Reading rooms, and acting on who is in them.
 */

@DisplayName("Rooms")
class RoomControllerTests extends StaffTestBase {
    private static final String ROOM = "rooms/1-ABCDEF";

    @BeforeEach
    void prepare() {
        connect();
    }

    @Test
    @DisplayName("Codes come with readable names")
    void testNames() {
        JsonObject room = get(ROOM);
        Assertions.assertEquals("Up Your Arsenal", room.get("gameName").getAsString());
        Assertions.assertEquals("Metropolis", room.get("mapName").getAsString());
        Assertions.assertEquals("Deathmatch", room.get("modeName").getAsString());
        Assertions.assertEquals("Room ABCDEF", room.get("name").getAsString());
        Assertions.assertEquals("Player", room.get("hostName").getAsString());

        JsonObject member = room.getAsJsonArray("members").get(0).getAsJsonObject();
        Assertions.assertEquals("PAL", member.get("discName").getAsString());
        Assertions.assertEquals("No mods", member.get("modSetName").getAsString());
        Assertions.assertEquals("Up Your Arsenal", get("overview").getAsJsonObject("names").getAsJsonObject("games").get("rac3-60-1").getAsString());
        Assertions.assertEquals(16, get("catalog").getAsJsonObject("maps").getAsJsonArray("rac3").size());
    }

    @Test
    @DisplayName("A moderator kicks with a reason, but only an administrator closes a room")
    void testModeration() {
        setRole(Role.MODERATOR);
        String kick = ROOM + "/members/2/kick";
        request(422, "POST", kick, Map.of());
        post(kick, Map.of("reason", "Flood"));
        Assertions.assertEquals(9, hub.getLastCommand().session());
        request(403, "POST", ROOM + "/close", Map.of("reason", "Maintenance"));

        setRole(Role.ADMIN);
        post(ROOM + "/close", Map.of("reason", "Maintenance"));
    }
}
