package com.openrac.hub.controllers;

import com.openrac.common.net.packets.model.admin.AdminCommand;
import com.openrac.common.net.packets.model.moderation.ActionSubmission;
import com.openrac.common.net.packets.model.moderation.GameAction;
import com.openrac.common.system.constants.AdminConstants;
import com.openrac.hub.model.GameServer;
import com.openrac.hub.system.constants.TelemetryConstants;
import com.openrac.hub.telemetry.ReportValidator;

import java.nio.BufferUnderflowException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Keeps moderation decisions made in games until the API has stored them. They survive a missed
 * poll, because the API acknowledges only committed writes.
 */

public final class SubmissionController {
    private static final Map<String, ActionSubmission> submissions = new LinkedHashMap<>(); // Under the class lock, by request id.

    private SubmissionController() {}

    /**
     * Queues a decision.
     * @param server The registration it came from, which must be an official one that takes them.
     * @param action The untrusted decision.
     */

    public static synchronized void submit(GameServer server, GameAction action) {
        // Moderation from a game needs a negotiated, verified region.
        if (!server.isOfficial() || !server.hasCapability(AdminConstants.GAME_ACTIONS)) throw new BufferUnderflowException();

        ReportValidator.validate(action);

        // The server sends it again, so a full queue only delays it.
        if (submissions.size() < TelemetryConstants.MAX_SUBMISSIONS)
            submissions.putIfAbsent(action.id(), new ActionSubmission(server.getId(), server.createSnapshot().getScope(), action));
    }

    /**
     * Ends a decision the API has stored.
     * @param result The API's answer, naming the request, the server and the session.
     * @return Whether it was still waiting.
     */

    static synchronized boolean complete(AdminCommand result) {
        ActionSubmission submission = submissions.get(result.room());

        // The answer must match the exact submission.
        if (submission == null || submission.server() != result.server() || submission.action().session() != result.session()) return false;

        submissions.remove(result.room());

        return true;
    }

    /**
     * @return The oldest decisions that still wait.
     */

    static synchronized List<ActionSubmission> getPending() {
        return submissions.values().stream().limit(TelemetryConstants.SUBMISSION_PAGE).toList();
    }
}
