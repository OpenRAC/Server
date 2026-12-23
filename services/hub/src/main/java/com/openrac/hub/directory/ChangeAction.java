package com.openrac.hub.directory;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * What a signed change does to an identity. The code is part of the signed text.
 */

public enum ChangeAction {
    START, // Registers the first device.
    CLAIM, // Takes or changes the name.
    MIGRATE, // Binds an old password account's name.
    LINK, // Approves another device.
    REVOKE, // Removes a device.
    RECOVER, // Replaces every device with the paper key.
    PENDING, // Starts the wait of a weaker recovery.
    REPLACE, // Ends that wait with the new device.
    CANCEL, // Vetoes the waiting recovery.
    DELETE, // Ends the identity.
    REMOVE, // Takes the name away, by a moderator.
    UNKNOWN; // Refused, but only after its signature is checked.

    private static final Map<String, ChangeAction> codes = Arrays.stream(values()).filter(action -> action != UNKNOWN)
            .collect(Collectors.toMap(ChangeAction::getCode, Function.identity()));

    private final String code = name().toLowerCase(Locale.ROOT);

    /**
     * @param code The action as signed.
     * @return The action, or UNKNOWN.
     */

    public static ChangeAction get(String code) {
        return codes.getOrDefault(code, UNKNOWN);
    }

    /**
     * @return The action as signed.
     */

    public String getCode() {
        return code;
    }

    /**
     * @return Whether it gives the identity a name.
     */

    boolean isNaming() {
        return this == CLAIM || this == MIGRATE;
    }

    /**
     * @return Whether its author must have worked for it, against mass registration.
     */

    boolean isWorkRequired() {
        return this == START || isNaming();
    }
}
