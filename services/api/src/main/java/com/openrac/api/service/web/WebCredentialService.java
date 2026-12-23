package com.openrac.api.service.web;

import com.openrac.api.database.Storage;
import com.openrac.api.model.message.web.WebRecoveryCodesResponse;
import com.openrac.api.model.request.web.WebResetRequest;
import com.openrac.common.database.Sql;
import com.openrac.common.database.staff.StaffDao;
import com.openrac.common.database.staff.StaffSessionDao;
import com.openrac.common.database.web.WebCredentialDao;
import com.openrac.common.database.web.WebCredentialRow;
import com.openrac.common.database.web.WebSessionDao;
import com.openrac.common.model.web.SignInMethod;
import com.openrac.common.net.packets.model.web.WebOperation;

import java.util.function.Function;

/**
 * Changes and recovers website passwords. Every change ends the account's other sessions.
 */

public final class WebCredentialService {
    private final Storage storage;
    private final WebHubService hub;
    private final WebRateLimiter limiter;
    private final WebPasswordService passwords;
    private final WebRecoveryCodeService codes;
    private final WebConfirmationService confirmations;
    private final WebSessionService sessions;

    /**
     * @param storage Holds the credentials.
     * @param hub Keeps the copy a memory hub migrates with.
     * @param limiter Counts wrong recovery codes.
     * @param passwords Accepts and hashes the new password.
     * @param codes Consumes and replaces recovery codes.
     * @param confirmations Checks recent proof again before a change.
     * @param sessions Signs the account back in.
     */

    public WebCredentialService(Storage storage, WebHubService hub, WebRateLimiter limiter, WebPasswordService passwords,
                                WebRecoveryCodeService codes, WebConfirmationService confirmations, WebSessionService sessions) {
        this.storage = storage;
        this.hub = hub;
        this.limiter = limiter;
        this.passwords = passwords;
        this.codes = codes;
        this.confirmations = confirmations;
        this.sessions = sessions;
    }

    /**
     * Replaces a forgotten password.
     * @param request The name, a recovery code and the new password.
     * @param peer The caller's address.
     * @return What is left to do in the request's transaction, which signs the account in.
     */

    public Function<Sql, WebIssuedSession> resetPassword(WebResetRequest request, String peer) {
        WebAttempt attempt = WebAttempt.ofRecovery(request.name(), peer);
        limiter.check(attempt);

        WebCredentialRow account = new WebCredentialDao(storage.getSql()).findByName(request.name());

        // Invalid recovery codes never trigger a password hash.
        if (account == null || !codes.isValid(storage.getSql(), account.accountId(), request.code())) throw limiter.fail(attempt);

        String passwordHash = passwords.createHash(request.newPassword());
        return sql -> completeReset(sql, request, account, passwordHash, attempt);
    }

    /**
     * Uses the recovery code up and stores the new password.
     * @param sql The request's transaction.
     * @param request The name, code and new password.
     * @param account The credential as it was read.
     * @param passwordHash The hash of the new password.
     * @param attempt The attempt that succeeded.
     * @return A fresh session.
     */

    private WebIssuedSession completeReset(Sql sql, WebResetRequest request, WebCredentialRow account, String passwordHash, WebAttempt attempt) {
        new StaffDao(sql).lock();

        // The name or password may have changed while hashing.
        if (!account.equals(new WebCredentialDao(sql).findByName(request.name()))) throw WebErrors.credentials();

        // A competing reset or code replacement may have won the race.
        if (!codes.isValid(sql, account.accountId(), request.code())) throw limiter.fail(attempt);

        codes.consume(sql, account.accountId(), request.code());
        limiter.clear(attempt);
        return change(sql, account.accountId(), SignInMethod.RECOVERY, passwordHash);
    }

    /**
     * Sets or changes the password of a confirmed account.
     * @param confirmation The proof of ownership.
     * @param password The player's choice.
     * @return What is left to do in the request's transaction, which signs the account back in.
     */

    public Function<Sql, WebIssuedSession> changePassword(WebConfirmation confirmation, String password) {
        String passwordHash = passwords.createHash(password);
        return sql -> {
            confirmations.recheck(sql, confirmation);
            return change(sql, confirmation.session().account(), SignInMethod.PASSWORD, passwordHash);
        };
    }

    /**
     * Replaces the recovery codes of a confirmed account.
     * @param sql The request's transaction.
     * @param confirmation The proof of ownership.
     * @return The new codes.
     */

    public WebRecoveryCodesResponse replaceCodes(Sql sql, WebConfirmation confirmation) {
        confirmations.recheck(sql, confirmation);
        return new WebRecoveryCodesResponse(codes.replace(sql, confirmation.session().account()));
    }

    /**
     * Ends every website and staff session along with the old password.
     * @param sql The request's transaction.
     * @param accountId The account.
     * @param method The proof it gave.
     * @param passwordHash The new hash.
     * @return A fresh session.
     */

    private WebIssuedSession change(Sql sql, long accountId, SignInMethod method, String passwordHash) {
        new WebCredentialDao(sql).replace(accountId, passwordHash);
        new WebSessionDao(sql).deleteByAccount(accountId);
        new StaffSessionDao(sql).deleteByAccount(accountId);

        // Only a memory hub has a separate migration verifier.
        if (storage.isMemory()) hub.call(WebOperation.PASSWORD, accountId, 0, "", passwordHash);

        return sessions.issue(sql, accountId, method);
    }
}
