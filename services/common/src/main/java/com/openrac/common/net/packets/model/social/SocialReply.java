package com.openrac.common.net.packets.model.social;

import java.util.List;

/**
 * The hub's answer to a {@link SocialRequest}. A successful read fills exactly one collection.
 * @param result OK, or a safe error code.
 * @param clans The clans asked for.
 * @param recoveries The recoveries asked for.
 * @param mirrors The mirrors asked for.
 */

public record SocialReply(String result, List<ClanSummary> clans, List<RecoverySummary> recoveries, List<MirrorSummary> mirrors) {
    /**
     * An answer with nothing to read.
     * @param result Mutation outcome or safe error code.
     */

    public SocialReply(String result) {
        this(result, List.of(), List.of(), List.of());
    }
}
