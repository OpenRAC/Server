package com.openrac.api.service.staff;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.system.constants.AuthConstants;
import com.openrac.api.utils.ExpiringMap;

import java.time.Clock;
import java.util.Locale;

/**
 * Bounds staff sign-ins and session checks by account and by address. The counts live outside the
 * database, so a rolled back transaction still counts.
 */

public final class AttemptLimiter {
    private final ExpiringMap<Attempts> accounts = new ExpiringMap<>(AuthConstants.MAX_WINDOWS, AuthConstants.ATTEMPT_WINDOW);
    private final ExpiringMap<Attempts> addresses = new ExpiringMap<>(AuthConstants.MAX_WINDOWS, AuthConstants.ATTEMPT_WINDOW);
    private final Clock clock;

    /**
     * @param clock Tells when a window ends.
     */

    public AttemptLimiter(Clock clock) {
        this.clock = clock;
    }

    /**
     * Counts one sign-in from an address.
     * @param network The caller's address, or its IPv6 network.
     * @return What the address did lately.
     */

    synchronized Attempts countAddress(String network) {
        return count(addresses, "IP:" + network, AuthConstants.MAX_ADDRESS_REQUESTS, AuthConstants.MAX_ADDRESS_FAILURES);
    }

    /**
     * Counts one sign-in to an account.
     * @param name The account's name as submitted.
     * @return What was tried on the account lately.
     */

    synchronized Attempts countName(String name) {
        return count(accounts, "NAME:" + name.toLowerCase(Locale.ROOT), AuthConstants.MAX_ACCOUNT_REQUESTS, AuthConstants.MAX_ACCOUNT_FAILURES);
    }

    /**
     * Counts one sign-in that starts from a website session.
     * @param account The session's account.
     */

    synchronized void countWebsite(long account) {
        count(accounts, "WEB:" + account, AuthConstants.MAX_ACCOUNT_REQUESTS, AuthConstants.MAX_ACCOUNT_FAILURES);
    }

    /**
     * Counts one session check from an address, apart from its sign-ins.
     * @param network The caller's address, or its IPv6 network.
     */

    public synchronized void countSessionCheck(String network) {
        count(addresses, "PEER:" + network, AuthConstants.MAX_SESSION_REQUESTS, AuthConstants.MAX_ADDRESS_FAILURES);
    }

    /**
     * Counts one session check of an operator.
     * @param account The operator.
     */

    public synchronized void countSessionCheck(long account) {
        count(accounts, "ACCOUNT:" + account, AuthConstants.MAX_SESSION_REQUESTS, AuthConstants.MAX_ADDRESS_FAILURES);
    }

    /**
     * Charges a wrong secret.
     * @param charged Everything the attempt counts against.
     */

    synchronized void fail(Attempts... charged) {
        for (Attempts attempts : charged) attempts.failures++;
    }

    /**
     * Forgets an account's wrong secrets once the right one came.
     * @param attempts What was tried on the account.
     */

    synchronized void forgive(Attempts attempts) {
        attempts.failures = 0;
    }

    /**
     * @param table Where the window is kept.
     * @param key Whose window.
     * @param maxRequests How many requests it holds.
     * @param maxFailures How many wrong secrets it holds.
     * @return The window, with this request counted.
     */

    private Attempts count(ExpiringMap<Attempts> table, String key, int maxRequests, int maxFailures) {
        long now = clock.millis();
        Attempts attempts = table.get(key, now);
        // The first request starts the window.
        if (attempts == null) {
            attempts = new Attempts();
            table.put(key, attempts, now);
        }
        attempts.requests++;
        // Guessing and flooding end in the same answer.
        if (attempts.requests > maxRequests || attempts.failures >= maxFailures) throw ApiException.limited("Wait before trying again.");

        return attempts;
    }

    /**
     * What one address or account did within its window.
     */

    static final class Attempts {
        private int requests;
        private int failures;
    }
}
