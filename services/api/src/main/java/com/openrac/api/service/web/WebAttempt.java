package com.openrac.api.service.web;

import java.util.Locale;

/**
 * The windows one secret counts against. A confirmation has no name or address, so a session cannot
 * escape its failures by moving.
 * @param pair One name from one address, or one account.
 * @param name The name from anywhere, or null for a confirmation.
 * @param address The address against any name, or null for a confirmation.
 */

record WebAttempt(String pair, String name, String address) {
    private static final String PASSWORD = "password:";
    private static final String RECOVERY = "reset:";
    private static final String CONFIRMATION = "confirm:";

    /**
     * @param name The submitted name.
     * @param peer The caller's address.
     * @return The windows of a password sign-in.
     */

    static WebAttempt ofPassword(String name, String peer) {
        return of(PASSWORD, name, peer);
    }

    /**
     * @param name The submitted name.
     * @param peer The caller's address.
     * @return The windows of a recovery code.
     */

    static WebAttempt ofRecovery(String name, String peer) {
        return of(RECOVERY, name, peer);
    }

    /**
     * @param accountId The signed-in account.
     * @return The window of its confirmations.
     */

    static WebAttempt ofConfirmation(long accountId) {
        return new WebAttempt(CONFIRMATION + accountId, null, null);
    }

    /**
     * @param kind Keeps passwords and recovery codes apart.
     * @param name The submitted name.
     * @param peer The caller's address.
     * @return The three windows of the attempt.
     */

    private static WebAttempt of(String kind, String name, String peer) {
        String nameKey = kind + name.toLowerCase(Locale.ROOT);
        return new WebAttempt(nameKey + "\n" + peer, nameKey, kind + peer);
    }

    /**
     * @return Whether only the signed-in account is charged.
     */

    boolean isConfirmation() {
        return name == null;
    }
}
