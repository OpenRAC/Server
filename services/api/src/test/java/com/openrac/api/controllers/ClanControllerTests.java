package com.openrac.api.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffTestBase;
import com.openrac.api.model.auth.Role;

import java.util.Map;

/**
 * Reading and moderating clans through the hub.
 */

@DisplayName("Clans")
class ClanControllerTests extends StaffTestBase {
    private static final String MODERATE = "clans/2/moderate";

    @BeforeEach
    void prepare() {
        enroll();
    }

    @Test
    @DisplayName("Viewers read clans")
    void testReads() {
        setRole(Role.VIEWER);
        Assertions.assertEquals(1, countItems("clans"));
        Assertions.assertEquals("Bolts", get("clans/2").get("name").getAsString());
    }

    @Test
    @DisplayName("Moderation is bound to a revision, needs a reason and is audited")
    void testModeration() {
        Map<String, Object> clear = Map.of("action", "CLEAR_NOTICE", "revision", 1, "reason", "Abuse");
        setRole(Role.MODERATOR);
        request(403, "POST", MODERATE, clear);
        setRole(Role.ADMIN);
        request(422, "POST", MODERATE, Map.of("action", "DISBAND", "revision", 1));
        request(422, "POST", MODERATE, Map.of("action", "REMOVE_MEMBER", "revision", 1, "reason", "Abuse"));
        request(403, "POST", MODERATE, Map.of("action", "REMOVE_MEMBER", "account", 1, "revision", 1, "reason", "Abuse"));
        post(MODERATE, clear);
        post(MODERATE, Map.of("action", "REMOVE_MEMBER", "account", 2, "revision", 1, "reason", "Spam"));
        post(MODERATE, Map.of("action", "DISBAND", "revision", 1, "reason", "Abuse"));
        Assertions.assertEquals(1, countItems("audit?action=CLAN_CLEAR_NOTICE"));
    }
}
