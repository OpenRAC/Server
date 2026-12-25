package com.openrac.api.service.web;

import com.openrac.api.database.Storage;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.hub.HubLink;
import com.openrac.common.model.web.WebResult;
import com.openrac.common.net.packets.model.web.WebOperation;
import com.openrac.common.net.packets.model.web.WebReply;
import com.openrac.common.net.packets.model.web.WebRequest;

import java.util.EnumSet;
import java.util.Set;

/**
 * Sends player operations to the hub, which owns names, keys and friendships.
 */

public final class WebHubService {
    private static final Set<WebOperation> accountChanges = EnumSet.of(WebOperation.REGISTER, WebOperation.DELETE, WebOperation.RENAME,
            WebOperation.SIGNED_IN, WebOperation.PASSWORD);
    private final HubLink hub;
    private final Storage storage;

    /**
     * @param hub The authenticated link.
     * @param storage The database that mirrors a hub without one.
     */

    public WebHubService(HubLink hub, Storage storage) {
        this.hub = hub;
        this.storage = storage;
    }

    /**
     * Runs an operation that must succeed.
     * @param operation What to do.
     * @param accountId The account doing it, 0 for nobody.
     * @param peerId The other account, or 0.
     * @param value The operation's text.
     * @param proof The operation's digest or credential.
     * @return The accepted reply.
     */

    WebReply call(WebOperation operation, long accountId, long peerId, String value, String proof) {
        WebReply reply = hub.web(new WebRequest(operation, accountId, peerId, value, proof));

        switch (WebResult.find(reply.result())) {
            case OK -> {}
            case TAKEN, CLOSE, COOLDOWN -> throw WebErrors.nameUnavailable();
            case PASSWORD -> throw WebErrors.credentials();
            case MISSING -> throw ApiException.missing();
            case PAUSED -> throw WebErrors.signupsClosed();
            case BUSY, QUOTA -> throw WebErrors.limited();
            case OWNER -> throw ApiException.forbidden();
            default -> throw ApiException.invalid();
        }

        // In memory the SQL projection must catch up before returning.
        if (accountChanges.contains(operation)) storage.refreshImmediately();

        return reply;
    }

    /**
     * @param name A name someone wants.
     * @return The hub's word for its state.
     */

    String checkName(String name) {
        return hub.web(new WebRequest(WebOperation.CHECK, 0, 0, name, "")).result();
    }

    /**
     * Reads a launcher sign-in, and consumes its approval.
     * @param proof The digest only the browser that started it can make.
     * @return The hub's reply, approved or not.
     */

    WebReply poll(String proof) {
        WebReply reply = hub.web(new WebRequest(WebOperation.POLL, 0, 0, "", proof));

        // The approving account may be newer than the mirror.
        if (isApproved(reply)) storage.refreshImmediately();

        return reply;
    }

    /**
     * @param reply The reply to a poll.
     * @return Whether a launcher approved the sign-in.
     */

    boolean isApproved(WebReply reply) {
        return WebResult.find(reply.result()) == WebResult.APPROVED;
    }

    /**
     * @return The key that hides a browser's network from the hub's logs.
     */

    String getNetworkKey() {
        return hub.networkKey();
    }
}
