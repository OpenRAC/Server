package com.openrac.api.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffTestBase;
import com.openrac.api.model.auth.Role;

import java.util.Map;

/**
 * Reading and cancelling account recoveries through the hub.
 */

@DisplayName("Recoveries")
class RecoveryControllerTests extends StaffTestBase {
    private static final String CANCEL = "recoveries/2/cancel";

    @BeforeEach
    void prepare() {
        enroll();
    }

    @Test
    @DisplayName("Viewers read recoveries")
    void testReads() {
        setRole(Role.VIEWER);
        Assertions.assertEquals(1, countItems("recoveries"));
        Assertions.assertEquals(3, get("recoveries/2").get("approvals").getAsInt());
    }

    @Test
    @DisplayName("Only an owner cancels, for a reason and the revision it saw, and every attempt is audited")
    void testCancel() {
        Map<String, Object> veto = Map.of("revision", 1, "reason", "Disputed");
        setRole(Role.ADMIN);
        request(403, "POST", CANCEL, veto);
        setRole(Role.OWNER);
        request(409, "POST", CANCEL, Map.of("revision", 2, "reason", "Disputed"));
        request(422, "POST", CANCEL, Map.of("revision", 1, "reason", " "));
        post(CANCEL, veto);
        Assertions.assertEquals(4, countItems("audit?action=CANCEL_RECOVERY"));
    }
}
