package com.openrac.api.service.web;

import com.openrac.api.database.Storage;
import com.openrac.api.model.message.web.WebNameResponse;
import com.openrac.api.model.request.web.WebRegisterRequest;
import com.openrac.api.system.constants.WebAuthConstants;
import com.openrac.api.utils.ExpiringMap;
import com.openrac.api.utils.TimeUtils;
import com.openrac.api.utils.auth.Secrets;
import com.openrac.common.database.Sql;
import com.openrac.common.database.staff.StaffDao;
import com.openrac.common.database.web.WebCredentialDao;
import com.openrac.common.database.web.WebCredentialRow;
import com.openrac.common.model.web.SignInMethod;
import com.openrac.common.model.web.WebResult;
import com.openrac.common.net.packets.model.web.WebOperation;
import com.openrac.common.utils.auth.PlayerKeys;

import java.time.Clock;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Checks names and registers accounts. A small puzzle per name makes bulk registration expensive.
 */

public final class WebRegistrationService {
    private static final Pattern solution = Pattern.compile("[0-9]{1," + WebAuthConstants.MAX_WORK_LENGTH + "}");
    private static final String SOLVED_PREFIX = "0".repeat(WebAuthConstants.WORK_ZEROS);
    private final ExpiringMap<Ticket> tickets = new ExpiringMap<>(WebAuthConstants.MAX_WORK_TICKETS, WebAuthConstants.WORK_LIFETIME);
    private final Storage storage;
    private final WebHubService hub;
    private final WebRateLimiter limiter;
    private final WebPasswordService passwords;
    private final WebRecoveryCodeService codes;
    private final WebSessionService sessions;
    private final Clock clock;

    /**
     * @param storage Tells a hub database from the in-memory mirror.
     * @param hub Reserves the name.
     * @param limiter Counts registrations per address.
     * @param passwords Accepts and hashes the password.
     * @param codes Issues the first recovery codes.
     * @param sessions Signs the new account in.
     * @param clock The service clock.
     */

    public WebRegistrationService(Storage storage, WebHubService hub, WebRateLimiter limiter, WebPasswordService passwords,
                                  WebRecoveryCodeService codes, WebSessionService sessions, Clock clock) {
        this.storage = storage;
        this.hub = hub;
        this.limiter = limiter;
        this.passwords = passwords;
        this.codes = codes;
        this.sessions = sessions;
        this.clock = clock;
    }

    /**
     * Checks a name at the hub, which knows reservations made moments ago.
     * @param name The wanted name.
     * @param peer The caller's address.
     * @return Its state, with a puzzle when it is free.
     */

    public WebNameResponse checkName(String name, String peer) {
        String status = hub.checkName(name);

        // Unavailable names need no puzzle.
        if (WebResult.find(status) != WebResult.FREE) return WebNameResponse.unavailable(status);

        String challenge = Secrets.createToken();
        long expires;

        synchronized (tickets) {
            expires = tickets.put(challenge, new Ticket(peer, name), clock.millis());
        }

        return WebNameResponse.available(status, challenge, TimeUtils.toIso(expires));
    }

    /**
     * Registers an account at the hub.
     * @param request The name, password and solved puzzle.
     * @param peer The caller's address.
     * @return What is left to do in the request's transaction, which signs the account in.
     */

    public Function<Sql, WebIssuedSession> register(WebRegisterRequest request, String peer) {
        redeem(request, peer);
        limiter.chargeRegistration(peer);

        try {
            String passwordHash = passwords.createHash(request.password());
            long accountId = hub.call(WebOperation.REGISTER, 0, 0, request.name(), passwordHash).account();
            return sql -> complete(sql, request.name(), new WebCredentialRow(accountId, passwordHash));
        } catch (RuntimeException failure) {
            // Only registrations accepted by the hub consume the daily allowance.
            limiter.refundRegistration(peer);
            throw failure;
        }
    }

    /**
     * Signs a new account in for the first time.
     * @param sql The request's transaction.
     * @param name The registered name.
     * @param account The account the hub created.
     * @return The session and its first recovery codes.
     */

    private WebIssuedSession complete(Sql sql, String name, WebCredentialRow account) {
        new StaffDao(sql).lock();
        WebCredentialDao credentials = new WebCredentialDao(sql);

        // Only a database hub inserts the credential with the account.
        if (storage.isMemory()) credentials.insert(account.accountId(), account.passwordHash());
        // Another request may have changed the account since.
        else if (!account.equals(credentials.findByName(name))) throw WebErrors.credentials();

        List<String> recoveryCodes = codes.replace(sql, account.accountId());
        return sessions.issue(sql, account.accountId(), SignInMethod.PASSWORD).withRecoveryCodes(recoveryCodes);
    }

    /**
     * Consumes a puzzle, solved or not. It reserves one spelling, even on a retry.
     * @param request The name and the solved puzzle.
     * @param peer The caller's address.
     */

    private void redeem(WebRegisterRequest request, String peer) {
        Ticket ticket;

        synchronized (tickets) {
            ticket = tickets.remove(request.challenge(), clock.millis());
        }

        // Tickets expire on our clock, not on the caller's.
        if (ticket == null || !ticket.name.equals(request.name()) || !ticket.peer.equals(peer) || !isSolved(request.challenge(), request.work()))
            throw WebErrors.invalidWork();
    }

    /**
     * @param challenge The puzzle's ticket.
     * @param work The submitted number.
     * @return Whether it solves the puzzle.
     */

    private boolean isSolved(String challenge, String work) {
        return solution.matcher(work).matches() && PlayerKeys.hash(challenge + ":" + work).startsWith(SOLVED_PREFIX);
    }

    /**
     * An unsolved puzzle.
     * @param peer The address it was given to.
     * @param name The only name it registers.
     */

    private record Ticket(String peer, String name) {}
}
