package com.openrac.api.service.web;

import io.netty.util.NetUtil;

import com.openrac.api.model.message.web.WebLauncherResponse;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.system.constants.WebAuthConstants;
import com.openrac.api.utils.TimeUtils;
import com.openrac.api.utils.auth.Secrets;
import com.openrac.common.database.Sql;
import com.openrac.common.database.audit.AuditDao;
import com.openrac.common.database.audit.AuditRow;
import com.openrac.common.database.staff.StaffDao;
import com.openrac.common.model.web.SignInMethod;
import com.openrac.common.net.packets.model.web.WebOperation;
import com.openrac.common.net.packets.model.web.WebReply;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.WebNetwork;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.UUID;

/**
 * Signs a browser in through a launcher that already holds the player's key.
 */

public final class WebLauncherService {
    private static final String LINK = "openrac://login?code=%s&origin=%s";
    private static final String APPROVED_ACTION = "WEB_APPROVED";
    private final WebHubService hub;
    private final WebSessionService sessions;
    private final Clock clock;

    /**
     * @param hub Shows the code to launchers.
     * @param sessions Signs the approved account in.
     * @param clock The service clock.
     */

    public WebLauncherService(WebHubService hub, WebSessionService sessions, Clock clock) {
        this.hub = hub;
        this.sessions = sessions;
        this.clock = clock;
    }

    /**
     * Starts a sign-in. The launcher sees the short code, never the polling credential.
     * @param ip The browser's address, compared with the launcher's network.
     * @return The code and the polling credential.
     */

    public WebLauncherResponse start(String ip) {
        byte[] address = NetUtil.createByteArrayFromIpAddressString(ip);

        // Only a literal address has a network to compare.
        if (address == null) throw ApiException.invalid();

        String id = UUID.randomUUID().toString();
        String code = Secrets.toBase32(Secrets.createBytes(WebAuthConstants.LAUNCHER_CODE_BYTES));
        String token = Secrets.createToken();
        String network = WebNetwork.digest(hub.getNetworkKey(), code, address);
        String origin = WebAuthConstants.ORIGIN;

        hub.call(WebOperation.START, 0, 0, String.join(":", code, network, origin), createProof(id, token));
        return new WebLauncherResponse(id, code, LINK.formatted(code, URLEncoder.encode(origin, StandardCharsets.UTF_8)), token,
                TimeUtils.toIso(clock.millis() + WebAuthConstants.LAUNCHER_CODE_LIFETIME));
    }

    /**
     * Asks the hub for the state of a sign-in. An approval is handed out once.
     * @param id The sign-in's id.
     * @param token The polling credential.
     * @return The hub's reply.
     */

    public WebReply poll(String id, String token) {
        return hub.poll(createProof(id, token));
    }

    /**
     * @param reply The hub's reply to a poll.
     * @return Whether {@link #complete} may sign the browser in.
     */

    public boolean isApproved(WebReply reply) {
        return hub.isApproved(reply);
    }

    /**
     * Signs the browser in as the account that approved it.
     * @param sql The request's transaction.
     * @param accountId The approving account.
     * @param ip The browser's address, for the audit.
     * @return The session.
     */

    public WebIssuedSession complete(Sql sql, long accountId, String ip) {
        new StaffDao(sql).lock();
        WebIssuedSession session = sessions.issue(sql, accountId, SignInMethod.LAUNCHER);
        String actor = Long.toString(accountId);

        new AuditDao(sql).insert(new AuditRow(actor, APPROVED_ACTION, actor, "", AuditRow.OK, ip));
        return session;
    }

    /**
     * Binds an intercepted poll id to one origin and one browser.
     * @param id The sign-in's id.
     * @param token The polling credential.
     * @return The digest the hub knows the browser by.
     */

    private String createProof(String id, String token) {
        return PlayerKeys.hash(String.join(":", WebAuthConstants.ORIGIN, id, token));
    }
}
