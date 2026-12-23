package com.openrac.common.net.packets.model.admin;

import com.openrac.common.net.packets.model.policy.ServerPolicy;
import com.openrac.common.net.packets.model.policy.TrustScores;

/**
 * An operation for one server, from staff or from the hub's own policy.
 * @param request Its number, which the hub replaces before forwarding.
 * @param action What to do.
 * @param server The server's number in the hub's list, zero for every one.
 * @param room The room's join code, or empty.
 * @param session The session it is about, or zero.
 * @param message The action's text.
 * @param policy The new policy of a POLICY command, else null.
 * @param scores The new scores of a TRUST command, else null.
 * @param notice The structured notice of a NOTICE command, else null.
 */

public record AdminCommand(int request, AdminAction action, int server, String room, int session, String message, ServerPolicy policy, TrustScores scores,
                           ServerNotice notice) {
    /**
     * Trust commands have no structured notice.
     * @param request Its number, which the hub replaces before forwarding.
     * @param action What to do.
     * @param server The server's number in the hub's list, zero for every one.
     * @param room The room's join code, or empty.
     * @param session The session it is about, or zero.
     * @param message The action's text.
     * @param policy The new policy, or null.
     * @param scores The new scores, or null.
     */

    public AdminCommand(int request, AdminAction action, int server, String room, int session, String message, ServerPolicy policy, TrustScores scores) {
        this(request, action, server, room, session, message, policy, scores, null);
    }

    /**
     * Ordinary admin commands have no trust projection.
     * @param request Its number, which the hub replaces before forwarding.
     * @param action What to do.
     * @param server The server's number in the hub's list, zero for every one.
     * @param room The room's join code, or empty.
     * @param session The session it is about, or zero.
     * @param message The action's text.
     * @param policy The new policy, or null.
     */

    public AdminCommand(int request, AdminAction action, int server, String room, int session, String message, ServerPolicy policy) {
        this(request, action, server, room, session, message, policy, null);
    }
}
