package com.openrac.api.controllers;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffTestBase;
import com.openrac.api.model.auth.Role;

import java.util.List;
import java.util.Map;

/**
 * What every staff resource has in common, seen through all of them together.
 */

@DisplayName("Staff resources")
class ControllerRegistryTests extends StaffTestBase {
    @BeforeEach
    void prepare() {
        connect();
    }

    @Test
    @DisplayName("Server, room, session, player, analytics, fair play, audit and settings reads")
    void testReads() {
        Assertions.assertEquals(1, get("overview").get("playersOnline").getAsInt());
        Assertions.assertEquals(1, countItems("servers"));
        Assertions.assertTrue(get("servers/1").get("adminActions").getAsBoolean());
        Assertions.assertEquals(1, countItems("rooms?server=1&state=STARTED"));
        Assertions.assertTrue(get("rooms/1-ABCDEF").has("timeline"));
        Assertions.assertTrue(countItems("sessions/live") > 0);
        Assertions.assertTrue(get("events/stream").get("ready").getAsBoolean());
        Assertions.assertEquals(1, countItems("players?q=Play"));
        Assertions.assertTrue(get("players/2").has("identityLog"));
        Assertions.assertTrue(get("players?limit=1").has("nextCursor"));
        Assertions.assertEquals(1, countItems("players?cursor=1"));
        Assertions.assertTrue(get("settings").has("limits"));
        Assertions.assertTrue(get("admins").has("items"));
        get("sessions/live?reveal=true");
        Assertions.assertTrue(countItems("audit?action=REVEAL") > 0);
        Assertions.assertEquals(1, countItems("fairplay/events?type=SUSPICIOUS"));
        Assertions.assertEquals(1, countItems("fairplay/events?type=REFUSAL"));
        Assertions.assertEquals(5, getItem("analytics/refusals?bucket=minute&group=channel", 0).get("value").getAsInt());
        Assertions.assertEquals(1, countItems("analytics/peak_players?bucket=hour"));
        Assertions.assertEquals(1, countItems("analytics/chat?bucket=day"));
    }

    @Test
    @DisplayName("Unknown resources are missing, and malformed filters are invalid")
    void testRefusedReads() {
        request(404, "GET", "analytics/other", null);
        request(422, "GET", "rooms?limit=0", null);
        request(422, "GET", "matches?from=bad", null);
        request(404, "GET", "players/999", null);
        request(404, "GET", "servers/999", null);
        request(422, "GET", "servers/2147483648", null);
        request(404, "GET", "matches/999", null);
    }

    @Test
    @DisplayName("A viewer never sees peer addresses or IP ban values")
    void testViewer() {
        post("bans", Map.of("target", "ip", "value", PEER, "duration", 60, "reason", "Policy"));
        setRole(Role.VIEWER);
        for (String path : List.of("servers", "rooms", "rooms/1-ABCDEF", "sessions/live", "players/2", "audit", "bans"))
            Assertions.assertFalse(get(path).toString().contains(PEER), path);

        JsonObject menus = get("servers/1/ui");
        Assertions.assertFalse(menus.toString().contains("private"));
        Assertions.assertEquals("INVALID", menus.getAsJsonArray("items").get(0).getAsJsonObject().get("validation").getAsString());
    }

    @Test
    @DisplayName("A viewer changes nothing")
    void testViewerChanges() {
        setRole(Role.VIEWER);
        for (String path : List.of("bans", "players/2/mute", "players/2/notes", "servers/1/drain", "servers/1/notice", "rooms/1-ABCDEF/close",
                "rooms/1-ABCDEF/members/2/kick", "admins")) request(403, "POST", path, Map.of());

        request(403, "GET", "admins", null);
        request(403, "PATCH", "settings", Map.of("maintenance", true));
    }
}
