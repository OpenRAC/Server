package com.openrac.api.service.moderation;

import com.openrac.api.model.message.social.RecoveryResponse;
import com.openrac.api.net.http.PageRequest;
import com.openrac.common.net.packets.model.social.RecoverySummary;
import com.openrac.common.net.packets.model.social.SocialOperation;

import java.util.List;

/**
 * Shows which players asked for a new key, and stops requests that look stolen.
 */

public final class RecoveryService {
    private final SocialHubService hub;

    /**
     * @param hub Keeps the requests.
     */

    public RecoveryService(SocialHubService hub) {
        this.hub = hub;
    }

    /**
     * @param page Which part of the list.
     * @return The requests, and one more when there are.
     */

    public List<RecoveryResponse> getRecoveries(PageRequest page) {
        return hub.list(SocialOperation.RECOVERIES, page).recoveries().stream().map(RecoveryService::describe).toList();
    }

    /**
     * @param account An account.
     * @return Its request.
     */

    public RecoveryResponse getRecovery(long account) {
        return describe(hub.find(SocialOperation.RECOVERY, account).recoveries().getFirst());
    }

    /**
     * @param account The account.
     * @param revision The request as the operator saw it.
     */

    public void cancel(long account, long revision) {
        hub.change(SocialOperation.CANCEL_RECOVERY, account, revision, 0);
    }

    /**
     * @param recovery A request as the hub knows it.
     * @return It as staff see it.
     */

    private static RecoveryResponse describe(RecoverySummary recovery) {
        return new RecoveryResponse(recovery.account(), recovery.revision(), recovery.state(), recovery.method(), recovery.approvals(),
                recovery.readyAt(), recovery.vetoedAt(), recovery.blockedUntil());
    }
}
