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
            sql.update("INSERT INTO verified_rankings VALUES (?, ?, 1, 0, 0, 0, 0, 0, 1000)", account, Math.min(2, account));

        Assertions.assertEquals(1, get("verified-rankings/2").get("position").getAsInt());
        Assertions.assertEquals(3, get("verified-rankings/1").get("position").getAsInt());
    }
}
