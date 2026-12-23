package com.openrac.api.service.web;

import com.openrac.api.database.Storage;
import com.openrac.api.model.auth.WebSession;
import com.openrac.api.system.constants.WebAuthConstants;
import com.openrac.common.database.Sql;
import com.openrac.common.database.staff.StaffDao;
import com.openrac.common.database.web.WebCredentialDao;
import com.openrac.common.model.web.SignInMethod;

import java.time.Clock;
import java.util.Objects;

/**
 * Restricts password changes and destructive actions to recent proof: the password, or a launcher
 * sign-in minutes ago.
 */

public final class WebConfirmationService {
    private final Storage storage;
    private final WebRateLimiter limiter;
    private final WebPasswordService passwords;
    private final WebSessionService sessions;
    private final Clock clock;

    /**
     * @param storage Holds the credentials.
     * @param limiter Counts wrong passwords per account.
     * @param passwords Compares passwords.
     * @param sessions Reads the session again before the change.
     * @param clock The service clock.
     */

    public WebConfirmationService(Storage storage, WebRateLimiter limiter, WebPasswordService passwords, WebSessionService sessions, Clock clock) {
        this.storage = storage;
        this.limiter = limiter;
        this.passwords = passwords;
        this.sessions = sessions;
        this.clock = clock;
    }

    /**
     * Compares the password, unless a fresh launcher sign-in makes it unnecessary.
     * @param session The session asking.
     * @param password The submitted password, or empty.
     * @return The proof, checked again before the change commits.
     */

    public WebConfirmation confirm(WebSession session, String password) {
        String passwordHash = new WebCredentialDao(storage.getSql()).findHash(session.account());

        // A player without a password can only confirm with the launcher.
        if (isFreshLauncher(session)) return new WebConfirmation(session, passwordHash, true);

        WebAttempt attempt = WebAttempt.ofConfirmation(session.account());
        limiter.check(attempt);
        passwords.verify(password, passwordHash, attempt);
        return new WebConfirmation(session, passwordHash, false);
    }

    /**
     * Checks the proof again after waiting for the operator lock.
     * @param sql The request's transaction.
     * @param confirmation The proof given before it.
     */

    void recheck(Sql sql, WebConfirmation confirmation) {
        new StaffDao(sql).lock();
        WebSession session = confirmation.session();
        boolean sameSession = session.equals(sessions.resolveHash(sql, session.tokenHash()));
        boolean samePassword = Objects.equals(confirmation.passwordHash(), new WebCredentialDao(sql).findHash(session.account()));

        // Another browser may have changed the password while this one waited.
        if (!sameSession || !samePassword || confirmation.launcher() && !isFreshLauncher(session)) throw WebErrors.credentials();

        accept(confirmation);
    }

    /**
     * Forgets the account's wrong confirmations.
     * @param confirmation The proof that was accepted.
     */

    void accept(WebConfirmation confirmation) {
        limiter.clear(WebAttempt.ofConfirmation(confirmation.session().account()));
    }

    /**
     * @param session A session.
     * @return Whether it came from a launcher minutes ago.
     */

    private boolean isFreshLauncher(WebSession session) {
        return session.method().equals(SignInMethod.LAUNCHER.getLabel()) && clock.millis() - session.issued() < WebAuthConstants.CONFIRMATION_WINDOW;
    }
}
