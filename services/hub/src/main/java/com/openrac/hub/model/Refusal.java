package com.openrac.hub.model;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Why the hub refuses a signed request. The launcher knows the public codes from the protocol; the
 * rest only name a broken record in tests and tools.
 */

public enum Refusal {
    BUSY(true),
    CLOSE(true),
    COOLDOWN(true),
    DEPTH(true),
    EXPIRED(true),
    HOME(true),
    LINKED(true),
    MISSING(true),
    OWNER(true),
    PASSWORD(true),
    QUORUM(true),
    QUOTA(true),
    STALE(true),
    TAKEN(true),
    WAIT(true),

    ACCOUNT(false),
    CERTIFICATE(false),
    CHAIN(false),
    CHECKPOINT(false),
    EMPTY(false),
    HUB(false),
    INVALID(false),
    MONTH(false),
    OCCUPIED(false),
    PAUSED(false), // Only the website asks for new accounts this way.
    SIGNATURE(false),
    SNAPSHOT(false),
    TIME(false),
    WORK(false);

    private static final Map<String, Refusal> codes = Arrays.stream(values()).collect(Collectors.toMap(Refusal::getCode, Function.identity()));

    private final boolean shared;
    private final String code = name().toLowerCase(Locale.ROOT);

    /**
     * @param shared Whether the protocol defines the code.
     */

    Refusal(boolean shared) {
        this.shared = shared;
    }

    /**
     * Refuses the request unless a rule holds.
     * @param accepted Whether it holds.
     */

    public void unless(boolean accepted) {
        // Never echo untrusted fields into replies or logs.
        if (!accepted) throw create();
    }

    /**
     * @return The exception that carries this refusal to the caller.
     */

    public IllegalArgumentException create() {
        return new IllegalArgumentException(code);
    }

    /**
     * Parse errors can carry the client's own text, so only a known code goes out.
     * @param exception What stopped the request.
     * @return The code for the launcher.
     */

    public static String getPublicCode(IllegalArgumentException exception) {
        Refusal refusal = codes.get(String.valueOf(exception.getMessage()));

        // Anything else reads as an invalid request.
        return refusal != null && refusal.shared ? refusal.code : INVALID.code;
    }

    /**
     * @param exception What stopped the request.
     * @return Whether it was this refusal.
     */

    public boolean isCause(IllegalArgumentException exception) {
        return code.equals(exception.getMessage());
    }

    /**
     * @return The code as the protocol spells it.
     */

    public String getCode() {
        return code;
    }
}
