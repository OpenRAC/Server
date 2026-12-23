package com.openrac.common.net.packets.model.web;

import java.util.List;
import java.util.Map;

/**
 * The hub's answer to a {@link WebRequest}. The only private fields permitted on this link belong to
 * the caller.
 * @param result OK, or a safe error code.
 * @param account The affected account, or zero.
 * @param devices The caller's devices.
 * @param friends The caller's friends, by account, with where they stand.
 * @param blocks The accounts the caller blocked.
 * @param clans The clans asked for.
 */

public record WebReply(String result, long account, List<String> devices, Map<Long, String> friends, List<Long> blocks, List<WebClan> clans) {
    /**
     * An answer with nothing to read.
     * @param result OK, or a safe error code.
     * @param account The affected account, or zero.
     */

    public WebReply(String result, long account) {
        this(result, account, List.of(), Map.of(), List.of(), List.of());
    }
}
