package com.openrac.api.service.web;

import com.openrac.api.database.Storage;
import com.openrac.api.model.auth.WebSession;
import com.openrac.api.model.message.web.WebDeletionResponse;
import com.openrac.api.model.message.web.WebRenameResponse;
import com.openrac.api.net.http.ApiException;
import com.openrac.common.database.Sql;
import com.openrac.common.database.staff.StaffDao;
import com.openrac.common.database.web.WebPlayerRow;
import com.openrac.common.net.packets.model.web.WebOperation;
import com.openrac.common.utils.auth.PlayerKeys;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;

/**
 * Renames and deletes accounts. A name bound to a key only changes by a signature, so those changes
 * finish in the launcher. A hub with a database locks the account in its own transaction, so the API
 * must not hold one while it asks.
 */

public final class WebIdentityService {
    private static final String DELETED = "deleted";
    private static final String LAUNCHER_REQUIRED = "launcher_required";
    private static final String RENAME_LINK = "openrac://rename?name=";
    private static final String DELETE_LINK = "openrac://delete?account=";
    private final Storage storage;
    private final WebHubService hub;
    private final WebViewerService viewers;
    private final WebSessionService sessions;
    private final WebConfirmationService confirmations;

    /**
     * @param storage Tells a hub database from the in-memory mirror.
     * @param hub Renames and deletes the account.
     * @param viewers Reads the account.
     * @param sessions Reads the session again before a rename.
     * @param confirmations Checks recent proof again before a deletion.
     */

    public WebIdentityService(Storage storage, WebHubService hub, WebViewerService viewers, WebSessionService sessions,
                              WebConfirmationService confirmations) {
        this.storage = storage;
        this.hub = hub;
        this.viewers = viewers;
        this.sessions = sessions;
        this.confirmations = confirmations;
    }

    /**
     * Renames the signed-in account.
     * @param session The session asking.
     * @param name The wanted name.
     * @return What is left to do in the request's transaction.
     */

    public Function<Sql, WebRenameResponse> rename(WebSession session, String name) {
        // The hub's own transaction checks the session.
        if (!storage.isMemory()) {
            WebRenameResponse response = rename(storage.getSql(), session, name);
            return sql -> response;
        }

        return sql -> {
            new StaffDao(sql).lock();
            return rename(sql, sessions.resolveHash(sql, session.tokenHash()), name);
        };
    }

    /**
     * Deletes a confirmed account.
     * @param confirmation The proof of ownership.
     * @return What is left to do in the request's transaction.
     */

    public Function<Sql, WebDeletionResponse> delete(WebConfirmation confirmation) {
        // The hub's own transaction checks the session and the password.
        if (!storage.isMemory()) {
            WebDeletionResponse response = delete(storage.getSql(), confirmation);
            confirmations.accept(confirmation);
            return sql -> response;
        }

        return sql -> {
            confirmations.recheck(sql, confirmation);
            return delete(sql, confirmation);
        };
    }

    /**
     * @param sql The runner to read with.
     * @param session The session asking.
     * @param name The wanted name.
     * @return The name in force, and the launcher link when a key must sign.
     */

    private WebRenameResponse rename(Sql sql, WebSession session, String name) {
        WebPlayerRow own = viewers.open(sql, session).getOwn();

        // Signed directory history can be changed only by its owner.
        if (own.isBound()) return new WebRenameResponse(own.name(), RENAME_LINK + encode(name));

        hub.call(WebOperation.RENAME, own.accountId(), 0, name, createProof(session, "", own));
        return new WebRenameResponse(name, null);
    }

    /**
     * @param name A name that may hold spaces.
     * @return The name percent-encoded, as the launcher reads it.
     */

    private static String encode(String name) {
        // The encoder writes a form's plus, which launchers keep as typed.
        return URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /**
     * @param sql The runner to read with.
     * @param confirmation The proof of ownership.
     * @return Whether the account is gone, and the launcher link when a key must sign.
     */

    private WebDeletionResponse delete(Sql sql, WebConfirmation confirmation) {
        WebPlayerRow own = viewers.open(sql, confirmation.session()).getOwn();

        // Staff must not vanish while their role is in force.
        if (own.isStaff()) throw WebErrors.staffAccount();

        // A bound account needs the same signed tombstone as game deletion.
        if (own.isBound()) return new WebDeletionResponse(LAUNCHER_REQUIRED, DELETE_LINK + own.accountId());

        // The hub compares the password that was just confirmed.
        if (confirmation.passwordHash() == null) throw ApiException.unauthorized();

        hub.call(WebOperation.DELETE, own.accountId(), 0, "", createProof(confirmation.session(), PlayerKeys.hash(confirmation.passwordHash()), own));
        return new WebDeletionResponse(DELETED, null);
    }

    /**
     * @param session The session asking.
     * @param verifier The digest of the confirmed password hash, or empty.
     * @param own The account as the API read it.
     * @return What the hub compares with its own records.
     */

    private static String createProof(WebSession session, String verifier, WebPlayerRow own) {
        return String.join(":", session.tokenHash(), verifier, own.name());
    }
}
