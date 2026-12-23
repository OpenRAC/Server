package com.openrac.api.service.web;

import com.openrac.api.database.Storage;
import com.openrac.api.model.request.web.WebSignInRequest;
import com.openrac.common.database.Sql;
import com.openrac.common.database.staff.StaffDao;
import com.openrac.common.database.web.WebCredentialDao;
import com.openrac.common.database.web.WebCredentialRow;
import com.openrac.common.model.web.SignInMethod;
import com.openrac.common.net.packets.model.web.WebOperation;

import java.util.function.Function;

/**
 * Signs players in with their website password.
 */

public final class WebSignInService {
    private final Storage storage;
    private final WebHubService hub;
    private final WebRateLimiter limiter;
    private final WebPasswordService passwords;
    private final WebSessionService sessions;

    /**
     * @param storage Holds the credentials.
     * @param hub Renews a name reservation kept in memory.
     * @param limiter Counts wrong passwords.
     * @param passwords Compares passwords.
     * @param sessions Signs the account in.
     */

    public WebSignInService(Storage storage, WebHubService hub, WebRateLimiter limiter, WebPasswordService passwords, WebSessionService sessions) {
        this.storage = storage;
        this.hub = hub;
        this.limiter = limiter;
        this.passwords = passwords;
        this.sessions = sessions;
    }

    /**
     * Compares the password. Unknown names take as long as known ones.
     * @param request The name and password.
     * @param peer The caller's address.
     * @return What is left to do in the request's transaction, which signs the account in.
     */

    public Function<Sql, WebIssuedSession> signIn(WebSignInRequest request, String peer) {
        WebAttempt attempt = WebAttempt.ofPassword(request.name(), peer);
        limiter.check(attempt);

        WebCredentialRow account = new WebCredentialDao(storage.getSql()).findByName(request.name());

        // An unknown name still costs a comparison.
        passwords.verify(request.password(), account == null ? null : account.passwordHash(), attempt);

        // A memory hub timestamps verified password logins before the audit transaction.
        if (storage.isMemory()) hub.call(WebOperation.SIGNED_IN, account.accountId(), 0, request.name(), account.passwordHash());

        return sql -> complete(sql, request.name(), account, attempt);
    }

    /**
     * Signs a proven account in, unless its password changed meanwhile.
     * @param sql The request's transaction.
     * @param name The submitted name.
     * @param account The credential the password matched.
     * @param attempt The attempt that succeeded.
     * @return The session.
     */

    private WebIssuedSession complete(Sql sql, String name, WebCredentialRow account, WebAttempt attempt) {
        new StaffDao(sql).lock();

        // A stale snapshot cannot authorize a new session.
        if (!account.equals(new WebCredentialDao(sql).findByName(name))) throw WebErrors.credentials();

        limiter.clear(attempt);
        return sessions.issue(sql, account.accountId(), SignInMethod.PASSWORD);
    }
}
