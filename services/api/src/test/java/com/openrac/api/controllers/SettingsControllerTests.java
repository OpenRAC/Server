package com.openrac.api.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffTestBase;
import com.openrac.api.model.auth.Role;
import com.openrac.common.net.packets.model.policy.ServerSettings;

import java.util.Map;

/**
 * The switches and limits of every official server.
 */

@DisplayName("Settings")
class SettingsControllerTests extends StaffTestBase {
    @Test
    @DisplayName("Only an owner changes them, and servers hear of it at once")
    void testUpdate() {
        connect();
        setRole(Role.ADMIN);
        request(403, "PATCH", "settings", Map.of("signupsOpen", false));

        setRole(Role.OWNER);
        request(200, "PATCH", "settings", Map.of("signupsOpen", false, "maintenance", true, "maintenanceMessage", "Down", "limits", Map.of("maxRooms", 5)));
        ServerSettings settings = hub.getLastCommand().policy().settings();
        Assertions.assertTrue(settings.maintenance());
        Assertions.assertEquals(5, settings.maxRooms());
        Assertions.assertFalse(settings.signupsOpen());
    }
}
