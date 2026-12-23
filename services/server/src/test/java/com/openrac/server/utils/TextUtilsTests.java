package com.openrac.server.utils;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Which addresses a client may be sent to.
 */

@DisplayName("Text")
class TextUtilsTests {
    @Test
    @DisplayName("Addresses with a login or without encryption are dropped")
    void testSecureUrl() {
        Assertions.assertTrue(TextUtils.toSecureUrl("https://trusted.test@elsewhere.test").isEmpty());
        Assertions.assertTrue(TextUtils.toSecureUrl("http://host.test").isEmpty());
    }
}
