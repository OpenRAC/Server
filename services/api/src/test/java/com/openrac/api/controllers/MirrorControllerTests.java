package com.openrac.api.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffTestBase;
import com.openrac.api.model.auth.Role;

/**
 * Reading the name directory's mirrors through the hub.
 */

@DisplayName("Mirrors")
class MirrorControllerTests extends StaffTestBase {
    @Test
    @DisplayName("Viewers read mirrors")
    void testReads() {
        enroll();
        setRole(Role.VIEWER);
        Assertions.assertEquals(1, countItems("mirrors"));
    }
}
