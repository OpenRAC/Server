package com.openrac.server.game.moderation;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;

/**
 * Exact addresses and the networks around them.
 */

@DisplayName("Subject keys")
class SubjectKeysTests {
    @Test
    @DisplayName("Private address and subnet")
    void testPrivateAddressAndSubnet() {
        InetSocketAddress first = new InetSocketAddress("192.0.2.1", 1);
        InetSocketAddress other = new InetSocketAddress("192.0.2.222", 2);
        Assertions.assertNotEquals(SubjectKeys.ofAddress(first, true), SubjectKeys.ofAddress(other, true));
        Assertions.assertEquals(SubjectKeys.ofAddress(first, false), SubjectKeys.ofAddress(other, false));
        Assertions.assertEquals(SubjectKeys.ofAddress(new InetSocketAddress("2001:db8::1", 1), false),
                SubjectKeys.ofAddress(new InetSocketAddress("2001:db8::ffff", 1), false));
        Assertions.assertTrue(SubjectKeys.ofAddress(new InetSocketAddress("2001:db8::1", 1), true).isEmpty());
    }
}
