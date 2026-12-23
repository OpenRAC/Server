package com.openrac.hub.directory;

import com.openrac.hub.model.Refusal;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * What a launcher asks the directory. A request is the operation's code, a colon and its argument.
 */

enum DirectoryOperation {
    CHECK, // Whether a name is free.
    WEB, // Approve a browser's sign-in.
    STATUS, // An identity's public state.
    APPLY, // Submit a signed change.
    PAIR, // Show a new device's code.
    FIND, // Look a code up.
    OWNER, // Whose device a key is.
    CERTIFICATE; // A device's chain of authorizations.

    private static final Map<String, DirectoryOperation> codes = Arrays.stream(values())
            .collect(Collectors.toMap(operation -> operation.name().toLowerCase(Locale.ROOT), Function.identity()));

    /**
     * @param code The operation as sent.
     * @return The operation.
     */

    static DirectoryOperation read(String code) {
        DirectoryOperation operation = codes.get(code);

        Refusal.INVALID.unless(operation != null);

        return operation;
    }
}
