package com.openrac.api.service.web;

import com.openrac.api.system.constants.AuthConstants;
import com.openrac.api.system.constants.WebAuthConstants;
import com.openrac.api.utils.auth.Passwords;
import com.openrac.api.utils.auth.Secrets;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;

/**
 * Accepts and compares website passwords, at the same cost as game accounts.
 */

public final class WebPasswordService {
    private static final Set<String> commonPasswords = Set.of("1234567890", "12345678910", "12345678901", "123456789012", "0123456789",
            "1234512345", "1111111111", "0000000000", "0987654321", "9876543210", "123456789a", "password123", "password1234",
            "password123!", "password1!", "password12", "password01", "password!!", "p@ssw0rd123", "qwertyuiop", "qwerty1234",
            "qwerty12345", "qwertyuiop123", "qwertyasdf", "asdfghjkl;", "abcdefghij", "abc1234567", "abc123456789", "iloveyou123",
            "letmein123", "admin12345", "administrator", "welcome123", "passwordpassword", "changeme123", "openrac123");
    private final String unknownHash = Passwords.hash(Secrets.createToken()); // Compared when an account has no password.
    private final WebRateLimiter limiter;

    /**
     * @param limiter Counts wrong passwords.
     */

    public WebPasswordService(WebRateLimiter limiter) {
        this.limiter = limiter;
    }

    /**
     * Hashes a new password.
     * @param password The player's choice.
     * @return Its bcrypt hash.
     */

    String createHash(String password) {
        boolean tooShort = password.codePointCount(0, password.length()) < WebAuthConstants.MIN_PASSWORD_LENGTH;

        // Changing the case does not make a common password rare.
        if (tooShort || isTooLong(password) || commonPasswords.contains(password.toLowerCase(Locale.ROOT))) throw WebErrors.weakPassword();

        return Passwords.hash(password);
    }

    /**
     * Compares a password, taking as long when there is nothing to compare it with.
     * @param password The submitted password.
     * @param expectedHash The stored hash, or null when there is none.
     * @param attempt The windows a wrong password counts against.
     */

    void verify(String password, String expectedHash, WebAttempt attempt) {
        // Bcrypt would ignore the end of a longer password.
        if (isTooLong(password)) throw limiter.fail(attempt);

        // Unknown names must cost the same bcrypt work.
        boolean matches = Passwords.matches(password, expectedHash == null ? unknownHash : expectedHash);

        // Nothing matches an unknown name, whatever bcrypt says.
        if (!matches || expectedHash == null) throw limiter.fail(attempt);
    }

    /**
     * @param password A password.
     * @return Whether bcrypt would ignore its end.
     */

    private boolean isTooLong(String password) {
        return password.getBytes(StandardCharsets.UTF_8).length > AuthConstants.MAX_PASSWORD_BYTES;
    }
}
