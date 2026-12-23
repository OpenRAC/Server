package com.openrac.api.utils;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Whose word counts about a caller's address.
 */

@DisplayName("Client addresses")
class AddressUtilsTests {
    private static final String PEER = "192.0.2.7";

    @Test
    @DisplayName("Untrusted forwarded peers cannot spoof the audited address")
    void testForwarding() {
        Assertions.assertEquals(PEER, AddressUtils.resolveClient(PEER, List.of("127.0.0.1")));
        Assertions.assertEquals(PEER, AddressUtils.resolveClient(PEER, List.of("127.0.0.1", "192.0.2.1")));
    }
}
