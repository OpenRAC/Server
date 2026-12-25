package com.openrac.api.service.staff;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.auth.StaffPrincipal;
import com.openrac.api.model.message.staff.OperatorResponse;
import com.openrac.api.model.message.staff.SessionTokenResponse;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.system.constants.AuthConstants;
import com.openrac.api.utils.TimeUtils;
import com.openrac.api.utils.auth.BearerTokens;
import com.openrac.api.utils.auth.Secrets;
import com.openrac.common.database.Sql;
import com.openrac.common.database.staff.StaffSessionDao;
import com.openrac.common.database.staff.StaffSessionRow;
import com.openrac.common.utils.auth.PlayerKeys;

import java.time.Clock;
import java.util.List;

/**
 * Keeps operators signed in. Only the digest of a token is ever stored.
 */

public final class StaffSessionService {
    private final AuthorityService authority;
    private final Clock clock;

    /**
     * @param authority Knows which servers an operator covers.
     * @param clock Tells when a session ends.
     */

    public StaffSessionService(AuthorityService authority, Clock clock) {
        this.authority = authority;
        this.clock = clock;
    }

    /**
     * @param sql The request's transaction or the pool.
     * @param token The bearer token of a request.
     * @return The operator it belongs to.
     */

    public StaffPrincipal find(Sql sql, String token) {
        long now = clock.millis();
        String hash = PlayerKeys.hash(token);
        StaffSessionRow session = new StaffSessionDao(sql).find(hash, now - AuthConstants.SESSION_LIFETIME, now - AuthConstants.SESSION_IDLE, now);
        // Unknown, idle and ended sessions look the same.
        if (session == null || !Secrets.isEqual(session.tokenHash(), hash)) throw ApiException.unauthorized();

        return new StaffPrincipal(session.account(), session.name(), Role.valueOf(session.role()), session.tokenHash());
    }

    /**
     * Pushes the idle deadline of a session back.
     * @param sql The request's transaction.
     * @param operator The operator who used it.
     */

    public void touch(Sql sql, StaffPrincipal operator) {
        new StaffSessionDao(sql).touch(operator.tokenHash(), clock.millis());
    }

    /**
     * Checks an open event stream again. Keeping one open does not count as use.
     * @param sql The pool.
     * @param authorization The header the stream was opened with.
     * @param chat Whether it also shows what players write.
     * @return Whether it may stay open.
     */

    public boolean isActive(Sql sql, String authorization, boolean chat) {
        try {
            StaffPrincipal operator = find(sql, BearerTokens.read(authorization));
            return !chat || operator.role().allows(Role.Permission.LIVE_CHAT);
        } catch (RuntimeException ended) {
            // Without a database nobody can prove the session either.
            return false;
        }
    }

    /**
     * @param sql The transaction that proved both factors.
     * @param account The operator.
     * @param launcher Whether the launcher's key signed for the first one.
     * @param recoveryCodes The codes to show once, empty unless the authenticator is new.
     * @return The session, with the only copy of its token.
     */

    SessionTokenResponse start(Sql sql, long account, boolean launcher, List<String> recoveryCodes) {
        long now = clock.millis();
        String token = Secrets.createToken();
        new StaffSessionDao(sql).insert(PlayerKeys.hash(token), account, launcher, now);
        return new SessionTokenResponse(token, TimeUtils.toIso(now + AuthConstants.SESSION_LIFETIME), recoveryCodes);
    }

    /**
     * Signs an operator out.
     * @param sql The request's transaction.
     * @param operator The operator who asks.
     */

    public void end(Sql sql, StaffPrincipal operator) {
        new StaffSessionDao(sql).delete(operator.tokenHash());
    }

    /**
     * Removes ended sessions. Every lookup already refuses them.
     * @param sql The pool.
     */

    public void deleteExpired(Sql sql) {
        long now = clock.millis();
        new StaffSessionDao(sql).deleteExpired(now - AuthConstants.SESSION_LIFETIME, now - AuthConstants.SESSION_IDLE);
    }

    /**
     * @param sql The request's transaction.
     * @param operator The operator who asks.
     * @return Who it is and what it may do.
     */

    public OperatorResponse describe(Sql sql, StaffPrincipal operator) {
        Role role = operator.role();
        return new OperatorResponse(new OperatorResponse.Account(operator.id(), operator.name()), role.getWireName(), role.getPermissions(),
                authority.getAppointment(sql, operator.id()).toResponse());
    }
}
