package com.openrac.hub.controllers;

import com.openrac.hub.system.constants.AuthConstants;

import java.net.InetAddress;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Counts wrong passwords per address, for the game's login and for the launcher's migration alike.
 */

final class AttemptController {
    private static final Map<InetAddress, Integer> failures = new ConcurrentHashMap<>(); // In the current window.

    private AttemptController() {}

    /**
     * @param address The peer's address, null for a test channel.
     */

    static void countFailure(InetAddress address) {
        // Test channels have no address to count against.
        if (address != null) failures.merge(address, 1, Integer::sum);
    }

    /**
     * Starts a new window.
     */

    static void clear() {
        failures.clear();
    }

    /**
     * @param address The peer's address, null for a test channel.
     * @return Whether it guessed too often and waits out the window.
     */

    static boolean isExhausted(InetAddress address) {
        return address != null && failures.getOrDefault(address, 0) >= AuthConstants.LOGIN_FAILURES;
    }
}
