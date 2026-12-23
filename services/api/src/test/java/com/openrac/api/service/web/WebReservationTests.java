package com.openrac.api.service.web;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffGrants;
import com.openrac.api.WebTestBase;
import com.openrac.api.model.auth.Role;
import com.openrac.common.moderation.Policies;
import com.openrac.common.net.packets.model.party.GameResult;
import com.openrac.hub.controllers.PolicyController;
import com.openrac.hub.controllers.StatsController;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Which reserved names an idle sweep may free.
 */

@DisplayName("Reserved names")
class WebReservationTests extends WebTestBase {
    @Test
    @DisplayName("A memory role or ban protects a reservation before the policy broadcast arrives")
    void testRetentionBeforeBroadcast() {
        register("Cedar");
        register("Moss");
        register("River");
        StaffGrants.grant(storage, 1, Role.OWNER);
        bearer = createStaffSession(1);
        request(200, "PUT", "/admins", Map.of("account", 2, "role", "viewer"));
        post("/bans", Map.of("target", "ACCOUNT", "value", "3", "reason", "Review", "duration", 60));
        directory.expireReservations(Instant.ofEpochSecond(now + 61L * 86400));
        Assertions.assertNotNull(accounts.getAccounts().find("Moss"));
        Assertions.assertNotNull(accounts.getAccounts().find("River"));
    }

    @Test
    @DisplayName("Idle sweeps preserve bindings, staff, sanctions and results and progress in small pages")
    void testProtectedNames() {
        register("Nick");
        bindNick();
        register("Cedar");
        StaffGrants.grant(storage, 2, Role.VIEWER);
        register("Moss");
        storage.getSql().update("INSERT INTO bans(id,target,subject,reason,actor,issued,expires) VALUES ('test','ACCOUNT','3','reason',1,0,1)");
        register("Maple");
        StatsController.getMemory().insertGame("LOCAL", "Test", new GameResult("rac3-60-1", "Match", 2, 44, 10, 1,
                List.of(new GameResult.Player(4, "Maple", 0, 1, 2, 4, false))));
        PolicyController.install(Policies.createCommand(storage.getSql(), true));
        try {
            for (int i = 0; i < 40; i++) accounts.getReservations().insert("Extra" + i, "unused");
            Instant later = Instant.ofEpochSecond(now + 61L * 86400);
            directory.expireReservations(later);
            Assertions.assertNull(accounts.getAccounts().find("Extra0"));
            Assertions.assertNotNull(accounts.getAccounts().find("Extra39"));
            directory.expireReservations(later);
            Assertions.assertNull(accounts.getAccounts().find("Extra39"));
            for (String saved : List.of("Nick", "Cedar", "Moss", "Maple")) Assertions.assertNotNull(accounts.getAccounts().find(saved));
        } finally {
            PolicyController.install(Policies.createCommand(storage.getSql()));
        }
    }
}
