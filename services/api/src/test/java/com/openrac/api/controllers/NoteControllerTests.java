package com.openrac.api.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffTestBase;
import com.openrac.api.model.auth.Role;

import java.util.Map;

/**
 * What staff write down about a player.
 */

@DisplayName("Notes")
class NoteControllerTests extends StaffTestBase {
    @Test
    @DisplayName("A moderator's note shows on the player")
    void testNote() {
        connect();
        setRole(Role.MODERATOR);
        post("players/2/notes", Map.of("note", "Review"));
        Assertions.assertEquals(1, get("players/2").getAsJsonArray("notes").size());
    }
}
