package com.openrac.api.service.web;

import com.openrac.api.database.Storage;
import com.openrac.api.model.auth.WebSession;
import com.openrac.api.model.message.web.WebSessionInfoResponse;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.system.constants.WebAuthConstants;
import com.openrac.api.utils.TimeUtils;
import com.openrac.api.utils.auth.Secrets;
import com.openrac.common.database.Sql;
import com.openrac.common.database.web.WebPlayerDao;
import com.openrac.common.database.web.WebSessionDao;
import com.openrac.common.database.web.WebSessionRow;
import com.openrac.common.model.web.SignInMethod;
import com.openrac.common.utils.auth.PlayerKeys;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

/**
 * Issues, resolves and ends website sessions. Staff sessions are never accepted here.
 */

public final class WebSessionService {
    private final Storage storage;
    private final Clock clock;

    /**
     * @param storage Tells a hub database from the in-memory mirror.
     * @param clock The service clock.
     */

    public WebSessionService(Storage storage, Clock clock) {
        this.storage = storage;
        this.clock = clock;
    }

    /**
     * Signs an account in.
     * @param sql The transaction that proved the account.
     * @param accountId The account.
     * @param method The proof it gave.
     * @return The session, with the only copy of its token.
     */

    WebIssuedSession issue(Sql sql, long accountId, SignInMethod method) {
        String token = Secrets.createToken();
        long now = clock.millis();
        long expires = now + WebAuthConstants.SESSION_LIFETIME;

        // The database clock starts each new reservation period.
        if (!storage.isMemory()) new WebPlayerDao(sql).renewReservation(accountId);

        new WebSessionDao(sql).insert(new WebSessionRow(PlayerKeys.hash(token), UUID.randomUUID().toString(), accountId, method.getLabel(), now, expires));
        return new WebIssuedSession(accountId, token, expires, null);
    }

    /**
     * @param sql The runner to read with.
     * @param token The bearer token of a request.
     * @return Its live session.
     */

    public WebSession resolve(Sql sql, String token) {
        return resolveHash(sql, PlayerKeys.hash(token));
    }

    /**
     * Reads a session again, once nothing else can change it.
     * @param sql The transaction holding the operator lock.
     * @param tokenHash The digest of its token.
     * @return The live session.
     */

    WebSession resolveHash(Sql sql, String tokenHash) {
        WebSessionRow session = new WebSessionDao(sql).find(tokenHash, clock.millis());

        // Unknown, expired and ended sessions look the same.
        if (session == null) throw ApiException.unauthorized();

        return new WebSession(session.accountId(), session.tokenHash(), session.method(), session.issued());
    }

    /**
     * @param sql The runner to read with.
     * @param current The session asking.
     * @return Every live session of its account, newest first.
     */

    public List<WebSessionInfoResponse> getSessions(Sql sql, WebSession current) {
        return new WebSessionDao(sql).findByAccount(current.account(), clock.millis()).stream().map(session ->
                new WebSessionInfoResponse(session.id(), session.method(), session.tokenHash().equals(current.tokenHash()),
                        TimeUtils.toIso(session.issued()), TimeUtils.toIso(session.expires()))).toList();
    }

    /**
     * Signs the requesting browser out.
     * @param sql The request's transaction.
     * @param current The session to end.
     */

    public void logout(Sql sql, WebSession current) {
        new WebSessionDao(sql).deleteByToken(current.tokenHash());
    }

    /**
     * Ends one session of the account, or all but the one asking.
     * @param sql The request's transaction.
     * @param current The session asking.
     * @param id The session to end, or null for all others.
     */

    public void end(Sql sql, WebSession current, String id) {
        WebSessionDao sessions = new WebSessionDao(sql);

        // Omission preserves the requesting device.
        if (id == null) {
            sessions.deleteOthers(current.account(), current.tokenHash());
            return;
        }

        // Another player's session is not worth confirming.
        if (!sessions.contains(current.account(), id)) throw ApiException.missing();

        sessions.deleteById(current.account(), id);
    }

    /**
     * Removes ended sessions. Every lookup already refuses them.
     * @param sql The runner on the pool.
     */

    public void sweep(Sql sql) {
        new WebSessionDao(sql).deleteExpired(clock.millis());
    }
}
