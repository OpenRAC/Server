package com.openrac.api.controllers;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffTestBase;

/**
 * Reading what staff did.
 */

@DisplayName("Audit")
class AuditControllerTests extends StaffTestBase {
    @Test
    @DisplayName("Revealing audit addresses cannot move a page underneath its reader")
    void testCursor() {
        connect();
        get("sessions/live?reveal=true");
        JsonObject first = get("audit?limit=1");
        long newest = first.getAsJsonArray("items").get(0).getAsJsonObject().get("id").getAsLong();
        long older = getItem("audit?limit=1&cursor=" + first.get("nextCursor").getAsString(), 0).get("id").getAsLong();
        Assertions.assertTrue(older < newest);
        request(422, "GET", "audit?cursor=bad", null);
    }
}
