package com.openrac.hub.controllers;

import io.netty.channel.Channel;

import com.openrac.common.net.packets.model.admin.AdminAction;
import com.openrac.common.net.packets.model.admin.AdminCommand;
import com.openrac.common.net.packets.model.admin.AdminOpcode;
import com.openrac.common.net.packets.model.admin.AdminReply;
import com.openrac.common.net.packets.model.policy.TrustScores;
import com.openrac.common.net.packets.out.AdminPacket;
import com.openrac.common.system.constants.AdminConstants;
import com.openrac.hub.model.GameServer;
import com.openrac.hub.system.constants.AdminLinkConstants;
import com.openrac.hub.system.constants.TelemetryConstants;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Forwards staff commands from the API to one server, and its acknowledgement back.
 */

public final class CommandController {
    private static final AtomicInteger requests = new AtomicInteger();
    private static final Map<Integer, PendingCommand> pending = new ConcurrentHashMap<>();

    private CommandController() {}

    /**
     * Runs a command.
     * @param api The authenticated API, which gets exactly one answer.
     * @param command The requested operation.
     */

    public static void execute(Channel api, AdminCommand command) {
        // The API may repeat an answer the server already has.
        if (command.action() == AdminAction.GAME_RESULT && !SubmissionController.complete(command)) {
            reply(api, "ALREADY_RECEIVED");
            return;
        }

        // A policy is for every server at once.
        if (command.action() == AdminAction.POLICY) {
            PolicyController.install(command);
            reply(api, "OK");
            return;
        }

        GameServer server = ServerController.find(command.server());

        // It may have left since the API looked.
        if (server == null) reply(api, "SERVER_NOT_FOUND");
        // Telemetry participation alone never implies action consent.
        else if (!server.hasCapability(AdminConstants.ACTIONS)) reply(api, "ACTIONS_DISABLED");
        else forward(api, server, command);
    }

    /**
     * @param api The authenticated API.
     * @param server A server that takes commands.
     * @param command The operation.
     */

    private static void forward(Channel api, GameServer server, AdminCommand command) {
        switch (command.action()) {
            case TRUST -> {
                // Registration numbers can repeat after a hub restart.
                boolean current = isCurrent(server, command.scores());

                // The scores may belong to an earlier registration.
                if (current) AdminPacket.send(server.getChannel(), AdminOpcode.APPLY, command);
                reply(api, current ? "OK" : "STALE_REGISTRATION");
            }
            case GAME_RESULT -> {
                AdminPacket.send(server.getChannel(), AdminOpcode.APPLY, command);
                reply(api, "OK");
            }
            default -> request(api, server, command);
        }
    }

    /**
     * Sends a command the server must acknowledge in time.
     * @param api The authenticated API.
     * @param server The server.
     * @param command The operation.
     */

    private static void request(Channel api, GameServer server, AdminCommand command) {
        int id = createRequestId();
        PendingCommand request = new PendingCommand(api, server);

        pending.put(id, request);
        api.eventLoop().schedule(() -> {
            // Unless the server has answered by now.
            if (pending.remove(id, request)) reply(api, "ACTION_TIMEOUT");
        }, AdminLinkConstants.COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS);

        AdminPacket.send(server.getChannel(), AdminOpcode.APPLY, new AdminCommand(id, command.action(), command.server(), command.room(), command.session(),
                command.message(), null, null, command.notice()));
    }

    /**
     * Takes a server's acknowledgement of a policy or a command.
     * @param server The answering server. Only the original one may complete a request.
     * @param result Its result.
     */

    public static void acknowledge(GameServer server, AdminReply result) {
        // Policies wait in the list, because their answer publishes the server.
        if (ListingController.acceptPolicy(server, result)) return;

        PendingCommand request = pending.get(result.request());

        // Ignore late replies and guessed ids from other regions.
        if (request == null || request.server != server || !pending.remove(result.request(), request)) return;

        reply(request.api, switch (result.result()) {
            case "OK", "ROOM_NOT_FOUND", "MEMBER_NOT_FOUND", "ACTIONS_DISABLED" -> result.result();
            default -> "ACTION_FAILED";
        });
    }

    /**
     * Delivers one terminal response per serialized API request.
     * @param api The authenticated API.
     * @param result The outcome's code.
     */

    private static void reply(Channel api, String result) {
        AdminPacket.send(api, AdminOpcode.RESPONSE, new AdminReply(0, result));
    }

    /**
     * Policies and commands share one sequence, so no answer fits both.
     * @return A new request id.
     */

    static int createRequestId() {
        return requests.incrementAndGet();
    }

    /**
     * @param server The server the scores are for.
     * @param scores The scores, or null.
     * @return Whether it takes them, and they belong to this hub and still count.
     */

    private static boolean isCurrent(GameServer server, TrustScores scores) {
        return server.hasCapability(AdminConstants.TRUST_SCORES) && scores != null && NetworkController.isCurrent(scores.boot())
                && scores.values().size() <= TelemetryConstants.MAX_SCORES && scores.expires() > System.currentTimeMillis();
    }

    /**
     * A command on its way, until the server acknowledges it or the timeout fires.
     * @param api Who asked.
     * @param server Who must answer.
     */

    private record PendingCommand(Channel api, GameServer server) {}
}
