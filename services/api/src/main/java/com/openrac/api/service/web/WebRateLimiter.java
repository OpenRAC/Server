package com.openrac.api.service.web;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.system.constants.WebAuthConstants;
import com.openrac.api.utils.ExpiringMap;

import java.time.Clock;

/**
 * Fixed windows for website requests and failed secrets. They live outside the database, so a
 * rolled back transaction still counts.
 */

public final class WebRateLimiter {
    private final ExpiringMap<Window> pairs = new ExpiringMap<>(WebAuthConstants.MAX_WINDOWS, WebAuthConstants.ATTEMPT_WINDOW);
    private final ExpiringMap<Window> names = new ExpiringMap<>(WebAuthConstants.MAX_WINDOWS, WebAuthConstants.ATTEMPT_WINDOW);
    private final ExpiringMap<Window> addresses = new ExpiringMap<>(WebAuthConstants.MAX_WINDOWS, WebAuthConstants.ATTEMPT_WINDOW);
    private final ExpiringMap<Window> registrations = new ExpiringMap<>(WebAuthConstants.MAX_WINDOWS, WebAuthConstants.REGISTRATION_WINDOW);
    private final Clock clock;

    /**
     * @param clock The service clock.
     */

    public WebRateLimiter(Clock clock) {
        this.clock = clock;
    }

    /**
     * Charges one request to an address.
     * @param allowance What the request is for.
     * @param peer The caller's address, or its IPv6 network.
     */

    public synchronized void charge(WebAllowance allowance, String peer) {
        charge(addresses, allowance.getKey(peer), allowance.getLimit());
    }

    /**
     * Charges one new account to an address.
     * @param peer The caller's address, or its IPv6 network.
     */

    synchronized void chargeRegistration(String peer) {
        charge(registrations, peer, WebAuthConstants.MAX_REGISTRATIONS);
    }

    /**
     * Gives back the charge of an account the hub refused.
     * @param peer The caller's address, or its IPv6 network.
     */

    synchronized void refundRegistration(String peer) {
        Window window = registrations.get(peer, clock.millis());

        // The day may have ended while the hub answered.
        if (window != null) window.count--;
    }

    /**
     * Refuses an attempt whose windows are full, before any secret is compared.
     * @param attempt The windows it counts against.
     */

    synchronized void check(WebAttempt attempt) {
        check(pairs, attempt.pair(), WebAuthConstants.MAX_PAIR_FAILURES);

        // A confirmation only counts against its own account.
        if (attempt.isConfirmation()) return;

        check(names, attempt.name(), WebAuthConstants.MAX_NAME_FAILURES);
        check(addresses, attempt.address(), WebAuthConstants.MAX_ADDRESS_FAILURES);
    }

    /**
     * Charges a wrong secret.
     * @param attempt The windows it counts against.
     * @return The refusal to throw.
     */

    synchronized ApiException fail(WebAttempt attempt) {
        check(attempt);
        charge(pairs, attempt.pair(), WebAuthConstants.MAX_PAIR_FAILURES);

        // A confirmation only counts against its own account.
        if (!attempt.isConfirmation()) {
            charge(names, attempt.name(), WebAuthConstants.MAX_NAME_FAILURES);
            charge(addresses, attempt.address(), WebAuthConstants.MAX_ADDRESS_FAILURES);
        }

        return WebErrors.credentials();
    }

    /**
     * Forgets the failures of one name from one address after a success.
     * @param attempt The attempt that succeeded.
     */

    synchronized void clear(WebAttempt attempt) {
        pairs.remove(attempt.pair(), clock.millis());
    }

    /**
     * @param windows The table to look in.
     * @param key The window's key.
     * @param limit The charges it holds.
     */

    private void check(ExpiringMap<Window> windows, String key, int limit) {
        Window window = windows.get(key, clock.millis());

        // No window means nothing was charged lately.
        if (window != null && window.count >= limit) throw WebErrors.limited();
    }

    /**
     * @param windows The table to charge.
     * @param key The window's key.
     * @param limit The charges it holds.
     */

    private void charge(ExpiringMap<Window> windows, String key, int limit) {
        long now = clock.millis();
        Window window = windows.get(key, now);

        // The first charge starts the window.
        if (window == null) {
            window = new Window();
            windows.put(key, window, now);
        }

        // A full window refuses without counting further.
        if (window.count >= limit) throw WebErrors.limited();

        window.count++;
    }

    /**
     * The charges of one key until its entry expires.
     */

    private static final class Window {
        private int count;
    }
}
