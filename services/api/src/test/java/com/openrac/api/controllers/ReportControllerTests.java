package com.openrac.api.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffTestBase;
import com.openrac.api.model.auth.Role;
import com.openrac.common.net.packets.model.moderation.ActionSubmission;
import com.openrac.common.net.packets.model.moderation.GameOperation;

import java.util.List;
import java.util.Map;

/**
 * Reviewing what players reported from inside the game.
 */

@DisplayName("Reports")
class ReportControllerTests extends StaffTestBase {
    private static final Map<String, String> ACCEPTANCE = Map.of("decision", "accept", "reason", "Confirmed");

    @Test
    @DisplayName("Only an administrator who is no party to it reviews a report, and only once")
    void testReview() {
        connect();
        ActionSubmission report = createAction("a".repeat(64), GameOperation.REPORT, "", List.of());
        api.getServices().getModerationServices().getGameActions().accept(sql, report, System.currentTimeMillis());
        String path = "reports/" + getItem("reports", 0).get("id").getAsString() + "/review";
        setRole(Role.MODERATOR);
        request(403, "POST", path, ACCEPTANCE);

        setRole(Role.ADMIN);
        sql.update("UPDATE player_reports SET reporter = 1");
        request(403, "POST", path, ACCEPTANCE);
        sql.update("UPDATE player_reports SET reporter = 0, subject = 2");
        Assertions.assertEquals("REPORT_ACCEPT", post(path, ACCEPTANCE).get("status").getAsString());
        request(409, "POST", path, Map.of("decision", "dismiss", "reason", "Duplicate"));
        Assertions.assertEquals("REPORT_ACCEPT", getItem("reports", 0).get("status").getAsString());

        setRole(Role.VIEWER);
        request(403, "GET", "reports", null);
    }
}
