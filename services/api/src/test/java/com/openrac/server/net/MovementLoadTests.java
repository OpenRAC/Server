package com.openrac.server.net;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Keeps the load test playable: every change to the wire has to reach its players too.
 */

@DisplayName("Movement Load Tests")
class MovementLoadTests {

    @Test
    @DisplayName("A full room hears everybody's movement and events")
    public void testRoom() throws Exception {
        LoadReport.Result result = MovementLoad.run(LoadPlan.parse(new String[]{"players=24", "warmup=1", "seconds=2"}));

        // A refused message would lose all of its kind.
        Assertions.assertTrue(result.ticks().arrived() > result.ticks().expected() / 2, result.toString());
        Assertions.assertTrue(result.events().arrived() > result.events().expected() / 2, result.toString());
        Assertions.assertEquals(0, result.disconnects());
    }
}
