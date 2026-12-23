package com.openrac.api.model.request;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.ModerationConstants;
import com.openrac.api.system.constants.SocialConstants;
import com.openrac.common.net.packets.model.social.SocialOperation;

import java.util.Set;

/**
 * What staff do about a clan.
 * @param operation Whether to clear its notice, remove a member or disband it.
 * @param revision The clan as the operator saw it.
 * @param member The member to remove, zero for the other operations.
 * @param reason Why, for the audit.
 */

public record ClanModerationRequest(SocialOperation operation, long revision, long member, String reason) {
    private static final Set<SocialOperation> operations = Set.of(SocialOperation.CLEAR_NOTICE, SocialOperation.REMOVE_MEMBER, SocialOperation.DISBAND);

    /**
     * @param body A decoded body.
     * @return The operation.
     */

    public static ClanModerationRequest parse(RequestBody body) {
        String name = body.getText("action", SocialConstants.MAX_ACTION_LENGTH);
        SocialOperation operation = operations.stream().filter(candidate -> candidate.name().equals(name)).findFirst()
                .orElseThrow(ApiException::invalid);
        boolean removesMember = operation == SocialOperation.REMOVE_MEMBER;
        // Naming an account elsewhere means the operator expects something else.
        if (removesMember) body.requireOnly("action", "revision", "reason", "account");
        else body.requireOnly("action", "revision", "reason");

        return new ClanModerationRequest(operation, body.getNumericId("revision"), removesMember ? body.getNumericId("account") : 0,
                body.getText("reason", ModerationConstants.MAX_REASON_LENGTH));
    }
}
