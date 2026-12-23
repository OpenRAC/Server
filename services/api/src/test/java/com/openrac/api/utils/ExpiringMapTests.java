package com.openrac.api.utils;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A bounded table whose entries expire.
 */

@DisplayName("Expiring map")
class ExpiringMapTests {
    @Test
    @DisplayName("Eviction respects expiry even after a read or replacement")
    void testEviction() {
        ExpiringMap<String> table = new ExpiringMap<>(2, 100);
        table.put("first", "a", 0);
        table.put("second", "b", 1);
        Assertions.assertEquals("a", table.get("first", 2));
        table.put("third", "c", 3);
        Assertions.assertNull(table.get("first", 3));
        Assertions.assertEquals("b", table.get("second", 3));
        table.put("second", "d", 4);
        Assertions.assertNull(table.get("third", 103));
        Assertions.assertEquals("d", table.remove("second", 103));
        Assertions.assertNull(table.get("second", 103));
    }
}
