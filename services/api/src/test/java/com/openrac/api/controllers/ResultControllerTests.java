package com.openrac.api.controllers;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffTestBase;
import com.openrac.api.model.auth.Role;
import com.openrac.common.utils.auth.PlayerKeys;

import java.util.UUID;

/**
 * Reading signed match results, which are independent of what servers report.
 */

@DisplayName("Signed results")
class ResultControllerTests extends StaffTestBase {
    @Test
    @DisplayName("Viewers can detect corruption and inspect receipts")
    void testSignedIndex() {
        request(401, "GET", "signed-results", null);
        enroll();
        setRole(Role.VIEWER);
        UUID id = UUID.randomUUID();
        String path = "signed-results/" + id;
        request(404, "GET", path, null);
        request(422, "GET", "signed-results/bad", null);

        sql.update("INSERT INTO signed_results VALUES (?, ?, ?, ?)", id, PlayerKeys.hash("issuer"), 1, new byte[]{1});
        sql.update("INSERT INTO result_receipts VALUES (?, 'SERVER', 'CONFLICT', ?, ?, 1, 2, 3)", id, PlayerKeys.hash("other"),
                PlayerKeys.hash("row").repeat(2));
        Assertions.assertEquals(1, countItems("signed-results?limit=1"));
        JsonObject detail = get(path);
        Assertions.assertFalse(detail.get("verified").getAsBoolean());
        Assertions.assertFalse(detail.has("roster"));
        Assertions.assertEquals(1, detail.get("conflicts").getAsInt());
        Assertions.assertEquals(3, getItem(path + "/receipts", 0).get("count").getAsInt());
        Assertions.assertEquals(0, countItems("matches"));
    }
}
