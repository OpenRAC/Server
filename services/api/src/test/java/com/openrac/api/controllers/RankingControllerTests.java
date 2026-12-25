package com.openrac.api.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffTestBase;
import com.openrac.api.model.auth.Role;

/**
 * Reading a player's place in the ranking from signed results.
 */

@DisplayName("Verified ranking")
class RankingControllerTests extends StaffTestBase {
    @Test
    @DisplayName("Viewers can inspect tied ranks")
    void testTiedRanks() {
        enroll();
        setRole(Role.VIEWER);
        request(404, "GET", "verified-rankings/2", null);

        for (int account = 1; account <= 3; account++)
            insert(account, Math.min(2, account), "rac3-60-1");

        Assertions.assertEquals(1, get("verified-rankings/2").get("position").getAsInt());
        Assertions.assertEquals(3, get("verified-rankings/1").get("position").getAsInt());
    }

    @Test
    @DisplayName("Each game has a ladder of its own")
    void testGames() {
        enroll();
        setRole(Role.VIEWER);
        insert(1, 50, "rac3-60-1");
        insert(2, 90, "rac3-60-1");
        insert(1, 10, "rac4-60-1");

        Assertions.assertEquals(2, get("verified-rankings/1").get("position").getAsInt());
        Assertions.assertEquals(1, get("verified-rankings/1?game=rac4").get("total").getAsInt());
        Assertions.assertEquals(10, get("verified-rankings/1?game=rac4").get("points").getAsInt());
        request(404, "GET", "verified-rankings/2?game=rac4", null);
        request(422, "GET", "verified-rankings/2?game=rac2", null);
    }

    /**
     * @param account An account.
     * @param points Its points.
     * @param family The game's family.
     */

    private void insert(int account, int points, String family) {
        sql.update("INSERT INTO verified_rankings VALUES (?, ?, 1, 0, 0, 0, 0, 0, 1000, ?)", account, points, family);
    }
}
