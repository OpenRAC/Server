package com.openrac.api.tools;

import java.io.IOException;

/**
 * Lets the network test type the host's role command without a process of its own.
 */

public final class LocalRoles {
    /** Nothing to construct. */

    private LocalRoles() {}

    /**
     * @param arguments What the host types.
     * @return What the running API answers.
     * @throws IOException If no API listens.
     */

    public static String send(String... arguments) throws IOException {
        return RoleSocket.send(RoleCommand.parse(arguments));
    }
}
