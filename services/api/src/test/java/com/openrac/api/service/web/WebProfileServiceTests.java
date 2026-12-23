package com.openrac.api.service.web;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.WebTestBase;
import com.openrac.common.net.packets.model.party.GameResult;
import com.openrac.hub.controllers.StatsController;

import java.util.List;
import java.util.Map;

/**
 * What strangers and friends see of a player.
 */

@DisplayName("Website privacy")
class WebProfileServiceTests extends WebTestBase {
    @Test
    @DisplayName("Profiles, scoreboards, friendships and boards respect the same switches")
    void testPrivacy() {
        register("Nick");
        bindNick();
        String nick = bearer;
        register("Clank");
        bindClank();
        StatsController.getMemory().insertGame("LOCAL", "Test", new GameResult("rac3-60-1", "Match", 2, 44, 10, 1, List.of(
                new GameResult.Player(1, "Nick", 0, 1, 2, 4, false), new GameResult.Player(2, "Clank", 1, 4, 2, 16, true))));
        Assertions.assertEquals(2, get("leaderboards/overall").getAsJsonArray("items").size());
        Assertions.assertTrue(get("leaderboards/deathmatch?limit=1").has("nextCursor"));
        Assertions.assertEquals(1, get("leaderboards/deathmatch?search=nick").getAsJsonArray("items").size());
        request(422, "GET", "leaderboards/overall?season=other", null);
        request(422, "PATCH", "me", Map.of("profile", "everyone"));
        request(200, "PATCH", "me", Map.of("profile", "friends", "matches", "friends", "leaderboards", false));
        post("me/friends", Map.of("name", "Nick"));
        
        bearer = nick;
        request(404, "GET", "players/Clank", null);
        Assertions.assertEquals(1, get("me/friends").getAsJsonArray("items").size());
        request(200, "PUT", "me/friends/2", null);
        Assertions.assertEquals(1, get("players/Clank").getAsJsonArray("matches").size());
        Assertions.assertEquals(2, get("matches/1").getAsJsonArray("players").size());
        request(200, "DELETE", "me/friends/2", null);

        bearer = "";
        request(404, "GET", "players/Clank", null);
        request(404, "GET", "matches/1", null);
        Assertions.assertEquals(1, get("leaderboards/overall").getAsJsonArray("items").size());
    }

    @Test
    @DisplayName("Visitors hear that a public page is missing, and nothing about private ones")
    void testUnknownPages() {
        for (String path : List.of("players", "players/Nick/games", "players/Nick", "clans/none", "matches/1"))
            request(404, "GET", path, null);

        for (String path : List.of("nothing", "me", "me/nothing")) request(401, "GET", path, null);
    }
}
