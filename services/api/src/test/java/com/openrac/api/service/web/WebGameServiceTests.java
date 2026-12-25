package com.openrac.api.service.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.WebTestBase;
import com.openrac.common.net.packets.model.party.GameResult;
import com.openrac.hub.controllers.StatsController;

import java.security.GeneralSecurityException;
import java.util.List;

/**
 * Which games the website counts. One signed result is enough to stop trusting reports.
 */

@DisplayName("Website games")
class WebGameServiceTests extends WebTestBase {
    private static final int DEATHMATCH = 2;
    private static final long NICK = 1;
    private static final long CLANK = 2;
    private TestResults results;

    /**
     * Registers both players and reports one game between them.
     * @throws GeneralSecurityException If the server's key cannot be made.
     */

    @BeforeEach
    void prepare() throws GeneralSecurityException {
        results = new TestResults(storage.getSql());
        register("Nick");
        register("Clank");
        StatsController.getMemory().insertGame("LOCAL", "Test", new GameResult("rac3-60-1", "Match", DEATHMATCH, 44, 10, 1, List.of(
                new GameResult.Player(NICK, "Nick", 0, 1, 2, 4, false), new GameResult.Player(CLANK, "Clank", 1, 4, 2, 16, true))));
    }

    @Test
    @DisplayName("Reported games rank by score until a trusted server signs one")
    void testReportedGames() {
        checkStanding(0, "Clank", 1, 16);
        checkStanding(1, "Nick", 0, 4);
        Assertions.assertEquals("1", getOwnMatches().get(0).getAsJsonObject().get("id").getAsString());
    }

    @Test
    @DisplayName("Signed results replace every reported game and rank by the ladder's points")
    void testSignedResults() {
        String duel = results.insertDuel(1, DEATHMATCH, NICK, CLANK, false);
        checkStanding(0, "Nick", 1, 100);
        checkStanding(1, "Clank", 0, 10);
        request(404, "GET", "matches/1", null);
        Assertions.assertEquals(1, getOwnMatches().size());

        JsonObject match = getOwnMatches().get(0).getAsJsonObject();
        Assertions.assertEquals(duel, match.get("id").getAsString());
        Assertions.assertEquals(60, match.get("duration").getAsInt());

        // Nick keeps match history private, as every new account does.
        JsonArray players = match.getAsJsonArray("players");
        Assertions.assertEquals(1, players.size());
        Assertions.assertEquals("Clank", players.get(0).getAsJsonObject().get("name").getAsString());
    }

    @Test
    @DisplayName("Beating the same opponent again, or a new account, earns fewer ladder points")
    void testDiscounts() {
        results.insertDuel(1, DEATHMATCH, NICK, CLANK, true);

        // Half a win does not show until another completes it.
        checkStanding(0, "Nick", 0, 50);

        String repeat = results.insertDuel(2, DEATHMATCH, NICK, CLANK, false);
        checkStanding(0, "Nick", 1, 75);
        Assertions.assertEquals(repeat, getOwnMatches().get(0).getAsJsonObject().get("id").getAsString());
    }

    @Test
    @DisplayName("A mode board counts the games of that mode only")
    void testModeBoard() {
        results.insertDuel(1, 0, NICK, CLANK, false);
        Assertions.assertEquals(2, get("leaderboards/overall").getAsJsonArray("items").size());
        Assertions.assertTrue(get("leaderboards/deathmatch").getAsJsonArray("items").isEmpty());
        Assertions.assertEquals(2, get("leaderboards/siege").getAsJsonArray("items").size());
    }

    @Test
    @DisplayName("Deadlocked has boards of its own beside Up Your Arsenal's")
    void testDeadlocked() {
        results.insertDuel(1, DEATHMATCH, NICK, CLANK, false);
        results.insertArenaDuel(2, CLANK, NICK);

        JsonObject first = get("leaderboards/king_of_the_hill?game=rac4").getAsJsonArray("items").get(0).getAsJsonObject();

        Assertions.assertEquals("Clank", first.get("name").getAsString());
        Assertions.assertEquals(1, first.get("wins").getAsInt());
        Assertions.assertTrue(get("leaderboards/conquest?game=rac4").getAsJsonArray("items").isEmpty());
        checkStanding(0, "Nick", 1, 100);

        // Neither game has the other's boards.
        request(422, "GET", "leaderboards/siege?game=rac4", null);
        request(422, "GET", "leaderboards/king_of_the_hill", null);
        request(422, "GET", "leaderboards/overall?game=rac5", null);

        JsonObject stats = get("me/stats");

        Assertions.assertEquals(1, stats.getAsJsonObject("deadlocked").getAsJsonObject("kingOfTheHill").get("games").getAsInt());
        Assertions.assertEquals(1, stats.getAsJsonObject("overall").get("games").getAsInt());

        JsonObject match = getOwnMatches().get(0).getAsJsonObject();

        Assertions.assertEquals("rac4", match.get("game").getAsString());
        Assertions.assertEquals("Ghost Station", match.get("mapName").getAsString());
        Assertions.assertEquals("King of the Hill", match.get("modeName").getAsString());
    }

    /**
     * @param index The line on the overall board.
     * @param name The expected player.
     * @param wins The expected games won.
     * @param points The expected points.
     */

    private void checkStanding(int index, String name, int wins, int points) {
        JsonObject standing = get("leaderboards/overall").getAsJsonArray("items").get(index).getAsJsonObject();
        Assertions.assertEquals(name, standing.get("name").getAsString());
        Assertions.assertEquals(wins, standing.get("wins").getAsInt());
        Assertions.assertEquals(points, standing.get("points").getAsInt());
    }

    /**
     * @return The signed-in player's games, newest first.
     */

    private JsonArray getOwnMatches() {
        return get("me/matches").getAsJsonArray("items");
    }
}
