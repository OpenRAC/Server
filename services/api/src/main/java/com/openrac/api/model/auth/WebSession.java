package com.openrac.api.model.auth;

import com.openrac.common.model.web.SignInMethod;

/**
 * The player behind a website session.
 * @param account The account, zero for a visitor.
 * @param tokenHash The session's token, hashed.
 * @param method How the player signed in: password, recovery or launcher.
 * @param issued When, in milliseconds since 1970.
 */

public record WebSession(long account, String tokenHash, String method, long issued) {
    private static final WebSession visitor = new WebSession(0, "", "", 0);

    /**
     * @return The session of someone who is not signed in.
     */

    public static WebSession getVisitor() {
        return visitor;
    }

    /**
     * @return Whether nobody is signed in.
     */

    public boolean isVisitor() {
        return account == 0;
    }

    /**
     * @return Whether the launcher's key signed for it.
     */

    public boolean isLauncher() {
        return method.equals(SignInMethod.LAUNCHER.getLabel());
    }
}
