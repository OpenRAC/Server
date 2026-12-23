package com.openrac.api.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffTestBase;
import com.openrac.api.model.auth.Role;
import com.openrac.common.net.packets.model.admin.NoticeKind;

import java.util.Map;

/**
 * Notices to a server's players, and draining it.
 */

@DisplayName("Servers")
class ServerControllerTests extends StaffTestBase {
    private static final String NOTICE = "servers/1/notice";
    private static final String DRAIN = "servers/1/drain";

    @BeforeEach
    void prepare() {
        connect();
        setRole(Role.MODERATOR);
    }

    @Test
    @DisplayName("A notice is one short line with a known kind and a link the game can follow")
    void testNotice() {
        post(NOTICE, Map.of("message", "Welcome"));
        Assertions.assertEquals(NoticeKind.INFO, hub.getLastCommand().notice().kind());
        post(NOTICE, Map.of("kind", "WARNING", "text", "é".repeat(256), "action", "server:rules"));
        Assertions.assertEquals("server:rules", hub.getLastCommand().notice().action());
        Assertions.assertEquals(NoticeKind.WARNING, hub.getLastCommand().notice().kind());

        request(422, "POST", NOTICE, Map.of("text", "Missing kind"));
        request(422, "POST", NOTICE, Map.of("kind", "INFO", "text", "x".repeat(257)));
        request(422, "POST", NOTICE, Map.of("kind", "INFO", "text", "x", "action", "game:start"));
        request(422, "POST", NOTICE, Map.of("kind", "OTHER", "text", "x"));
    }

    @Test
    @DisplayName("Only an administrator drains a server, and one that merely reports refuses")
    void testDrain() {
        request(403, "POST", DRAIN, Map.of());
        setRole(Role.ADMIN);
        post(DRAIN, Map.of());

        hub.closeRoom();
        api.poll();
        request(409, "POST", DRAIN, Map.of());
    }
}
